// Rules every page, script and stylesheet must keep. Reads the files; nothing runs in a DOM.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const ROOT = new URL('../', import.meta.url);
const read = (url) => readFileSync(url, 'utf8');
const list = (dir, ext) => readdirSync(new URL(dir, ROOT)).filter((n) => n.endsWith(ext)).map((n) => dir + n);

const pages = list('./', '.html').map((path) => {
  const html = read(new URL(path, ROOT)).replace(/<!--[\s\S]*?-->/g, '');
  // Tags only, so text and attribute values can't look like markup.
  const tags = html.match(/<[a-z](?:"[^"]*"|'[^']*'|[^>"'])*>/gi) ?? [];
  const links = tags.flatMap((tag) => [...tag.matchAll(/\s(?:href|src)\s*=\s*(?:"([^"]*)"|'([^']*)')/gi)].map((m) => m[1] ?? m[2]));
  // Relative and root-absolute links are files of ours; schemes, //host and #anchors are not.
  const local = links
    .filter((l) => l && !/^([a-z][a-z0-9+.-]*:|\/\/|#|\?)/i.test(l))
    .map((l) => l.split(/[?#]/)[0].replace(/^\//, '') || 'index.html');
  return { path, html, tags, local };
});

test('everyPageHasTheBasics', () => {
  assert.ok(pages.length > 0);
  for (const { path, html, tags, local } of pages) {
    assert.match(html, /<html[^>]*\slang="[a-z]/i, `${path}: lang`);
    assert.match(html, /<title>\s*[^<\s][^<]*<\/title>/i, `${path}: title`);
    assert.match(html, /<meta[^>]*name="viewport"/i, `${path}: viewport`);
    assert.equal(tags.filter((t) => /^<main[\s>]|role="main"/i.test(t)).length, 1, `${path}: one main landmark`);
    const h1 = tags.filter((t) => /^<h1[\s>]/i.test(t)).length;
    const scripted = local.some((l) => l.endsWith('.js') && existsSync(new URL(l, ROOT))
      && /(el|createElement)\(\s*['"]h1['"]/.test(read(new URL(l, ROOT))));
    assert.ok(h1 === 1 || (h1 === 0 && scripted), `${path}: needs exactly one h1, found ${h1}`);
  }
});

test('everyLocalLinkExists', () => {
  for (const { path, local } of pages) {
    for (const l of local) assert.ok(existsSync(new URL(l, ROOT)), `${path}: ${l} is missing`);
  }
});

test('noInlineEventHandlers', () => {
  for (const { path, tags } of pages) {
    for (const tag of tags) {
      const names = tag.replace(/"[^"]*"|'[^']*'/g, '""');
      assert.doesNotMatch(names, /\son[a-z]+\s*=/i, `${path}: ${tag}`);
    }
  }
});

const scripts = list('js/', '.js').map((path) => ({ path, url: new URL(path, ROOT), code: read(new URL(path, ROOT)) }));

test('noHtmlStringsInScripts', () => {
  for (const { path, code } of scripts) {
    assert.doesNotMatch(code, /\.(inner|outer)HTML\b|\[['"](inner|outer)HTML['"]\]|\b(inner|outer)HTML\s*:|insertAdjacentHTML\s*\(|document\.write\s*\(/, path);
  }
});

const names = (clause) => clause.split(',').map((s) => s.trim()).filter(Boolean).map((s) => s.split(/\s+as\s+/));

function exportsOf(code) {
  const out = new Set();
  for (const m of code.matchAll(/^export\s+(?:async\s+)?(?:function\*?|class|const|let|var)\s+([\w$]+)/gm)) out.add(m[1]);
  for (const m of code.matchAll(/^export\s*\{([^}]*)\}/gm)) for (const [from, as] of names(m[1])) out.add(as ?? from);
  if (/^export\s+default\b/m.test(code)) out.add('default');
  return out;
}

test('everyRelativeImportExistsAndNamesARealExport', () => {
  for (const { path, url, code } of scripts) {
    const target = (spec) => {
      const file = new URL(spec, url);
      assert.ok(existsSync(fileURLToPath(file)), `${path}: ${spec} is missing`);
      return exportsOf(read(file));
    };
    // import x, { a as b } from './y.js' · export { a } from './y.js'
    for (const [, clause, spec] of code.matchAll(/^(?:import|export)\s+([\w$\s{},*]+?)\s+from\s+['"](\.[^'"]+)['"]/gm)) {
      const exported = target(spec);
      const braces = clause.match(/\{([^}]*)\}/);
      for (const [name] of braces ? names(braces[1]) : []) assert.ok(exported.has(name), `${path}: ${spec} does not export ${name}`);
      if (/^[\w$]/.test(clause) && !/^type\b/.test(clause)) assert.ok(exported.has('default'), `${path}: ${spec} has no default export`);
    }
    // import './y.js' and import('./y.js')
    for (const [, spec] of code.matchAll(/(?:^import\s+|\bimport\(\s*)['"](\.[^'"]+)['"]/gm)) target(spec);
  }
});

const styles = list('css/', '.css').map((path) => ({ path, css: read(new URL(path, ROOT)).replace(/\/\*[\s\S]*?\*\//g, '') }));

// An animation is covered by the file's own reduced-motion rule, or by app.css turning every
// animation off, which only helps if each page that loads the file also loads app.css.
test('everyAnimationRespectsReducedMotion', () => {
  const app = styles.find((s) => s.path === 'css/app.css').css;
  const killsAll = /@media[^{]*prefers-reduced-motion:\s*reduce[^{]*\{\s*\*,\s*\*::before,\s*\*::after\s*\{[^}]*animation:\s*none\s*!important/.test(app);
  for (const { path, css } of styles) {
    if (!/@keyframes|(^|[\s;{])animation(-name)?\s*:\s*(?!none)/.test(css)) continue;
    if (/@media[^{]*prefers-reduced-motion/.test(css)) continue;
    const users = pages.filter((p) => p.local.includes(path));
    assert.ok(killsAll && users.length > 0 && users.every((p) => p.local.includes('css/app.css')),
      `${path}: no prefers-reduced-motion rule covers its animations`);
  }
});
