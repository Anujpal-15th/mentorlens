import re
def rd(p): return open(p,encoding='utf-8',newline='').read()
def wr(p,s): open(p,'w',encoding='utf-8',newline='').write(s)
p='css/app.css'; raw=rd(p); nl='\r\n' if '\r\n' in raw else '\n'; s=raw.replace('\r\n','\n')
def sub(old,new,count=1):
    global s
    assert s.count(old)>=1,old
    s=s.replace(old,new,count)
head,body=s.split('\n*, *::before',1); body='\n*, *::before'+body

# radii
def radius(m):
    v=float(m[1])
    if v<=2: return m[0]
    return 'border-radius: var(--radius%s)'%('-xs' if v<=7 else '-sm' if v<=10 else '')
body=re.sub(r'border-radius: (\d+(?:\.\d+)?)px(?=[;\s]*[;}])',radius,body)
body=body.replace('border-radius: 999px','border-radius: var(--radius-pill)')
# type
def size(v):
    v=float(v)
    return 'var(--text-xs)' if v<=.78 else 'var(--text-sm)' if v<=.86 else 'var(--text-md)' if v<=.93 else None
body=re.sub(r'font-size: (0?\.[678]\d*|0\.9\d?|\.9\d?)rem',lambda m:('font-size: '+size(m[1])) if size(m[1]) else m[0],body)
body=re.sub(r'(font: \d00 )(0?\.\d+)rem',lambda m:m[1]+size(m[2]),body)
s=head+body

sub('''  --radius: 12px;
  --radius-sm: 8px;
''','''  --radius: 12px;
  --radius-sm: 8px;
  --radius-xs: 6px;
  --radius-pill: 999px;
  --space-1: 8px;
  --space-2: 12px;
  --space-3: 16px;
  --space-4: 24px;
  --text-xs: 0.75rem;
  --text-sm: 0.84rem;
  --text-md: 0.9rem;
  --topbar-h: 57px;
''')
sub('''  --shadow-lg:''','''  --shadow-md: 0 2px 4px rgba(16, 24, 40, 0.05), 0 6px 16px -6px rgba(16, 24, 40, 0.14);
  --shadow-lg:''')
sub('box-shadow: 0 2px 4px rgba(16, 24, 40, 0.05), 0 6px 16px -6px rgba(16, 24, 40, 0.12); }','box-shadow: var(--shadow-md); }')
sub('box-shadow: 0 3px 8px -3px rgba(16, 24, 40, 0.22); }','box-shadow: var(--shadow-md); }')

# spacing rhythm
for old,new in [
 ('.stack { display: flex; flex-direction: column; gap: 16px; }','.stack { display: flex; flex-direction: column; gap: var(--space-3); }'),
 ('gap: 16px; flex-wrap: wrap; margin-bottom: 20px; }','gap: var(--space-3); flex-wrap: wrap; margin-bottom: var(--space-4); }'),
 ('gap: 12px; padding: 14px 18px; border-bottom','gap: var(--space-2); padding: var(--space-2) var(--space-3); border-bottom'),
 ('.card-body { padding: 18px; }','.card-body { padding: var(--space-3); }'),
 ('.auth-card .card-body { padding: 26px; }','.auth-card .card-body { padding: var(--space-4); }'),
 ('minmax(320px, 1fr); gap: 18px;','minmax(320px, 1fr); gap: var(--space-3);'),
 ('340px; gap: 18px; align-items: start; margin-top: 18px; }','340px; gap: var(--space-3); align-items: start; margin-top: var(--space-3); }'),
 ('gap: 14px; padding: 16px; }','gap: var(--space-3); padding: var(--space-3); }'),
 ('margin-bottom: 18px; font-size','margin-bottom: var(--space-3); font-size'),
]: sub(old,new)

# dead rules
sub('.submit-hint { text-align: center; }\n','')
sub('.account-value, .saved-line {','.account-value {')
sub('.saved-line { font-weight: 600; color: var(--ink-2); }\n','')
for pre in ['.arr-cells {','.cell.is-flash {','.ptrs {','.nav-settings svg { display: none;']:
    s,n=re.subn(r'(?m)^'+re.escape(pre)+r'.*\n','',s); assert n==1,pre
s=s.replace('background: linear-gradient(90deg, #eef0ff, #f5f0ff);','background: var(--accent-soft);')

# top bar
sub('''.topbar {
  position: sticky; top: 0; z-index: 20;''','''/* Pages cross-fade into each other; the bar has its own name, so it stays put. */
@media (prefers-reduced-motion: no-preference) {
  @view-transition { navigation: auto; }
}
::view-transition { pointer-events: none; }
::view-transition-group(*), ::view-transition-old(*), ::view-transition-new(*) { animation-duration: var(--dur-2); }
.topbar {
  view-transition-name: topbar;
  min-height: var(--topbar-h); /* reserved before the script fills it */
  position: sticky; top: 0; z-index: 20;''')
sub('main { scroll-margin-top: 64px; }','main { scroll-margin-top: calc(var(--topbar-h) + var(--space-1)); }')
sub('#hints { scroll-margin-top: 64px; }','#hints { scroll-margin-top: calc(var(--topbar-h) + var(--space-1)); }')
sub('min-height: calc(100vh - 56px);','min-height: calc(100vh - var(--topbar-h));')
for line in ['  .topbar-inner { gap: 10px; }\n','  .brand span { display: none; }\n','  .nav a { padding: 6px 7px; font-size: var(--text-sm); }\n','  .account-email, .logout-label { display: none; }\n','  .account { flex: none; }\n']:
    sub(line,'')
a=s.index('@media (max-width: 760px) {\n  .nav-settings'); b=s.index('@media (prefers-reduced-motion: reduce) {\n  *,')
s=s[:a]+'''/* Small screens: brand and account on top, every link on its own row below. */
@media (max-width: 760px) {
  :root { --topbar-h: 93px; }
  .topbar-inner { height: auto; flex-wrap: wrap; gap: 0 var(--space-2); }
  .brand, .account { height: 48px; }
  .account { flex: 1; justify-content: flex-end; }
  .nav { order: 1; width: 100%; height: 44px; align-items: center; justify-content: space-between; }
}
'''+s[b:]
wr(p,s.replace('\n',nl))

p='js/ui.js'; s=rd(p)
old="      // On narrow screens only the icon shows; the text stays readable to screen readers.\n"
if '\r\n' in s: old=old.replace('\n','\r\n')
assert old in s; s=s.replace(old,'')
old="signedIn ? link('settings.html', [icon('settings'), el('span', {}, 'Settings')], 'settings', 'nav-settings') : null,"
assert old in s; s=s.replace(old,"signedIn ? link('settings.html', 'Settings', 'settings') : null,")
s=s.replace("const link = (href, label, key, cls) => el('a', { href, class: cls, ","const link = (href, label, key) => el('a', { href, ")
wr(p,s)

p='js/motion.js'; s=rd(p); nl='\r\n' if '\r\n' in s else '\n'
old="export function countUp(node, to, prefix = '') {"+nl
assert old in s
s=s.replace(old,old+"  if (!motionOK()) { node.textContent = prefix + to; return; }"+nl)
wr(p,s)

p='tests/ui.test.js'; s=rd(p); nl='\r\n' if '\r\n' in s else '\n'
s+='''
test('pageTransitionsAreOffForReducedMotionAndNoNavLinkIsHidden', () => {
  const css = readFileSync(new URL('../css/app.css', import.meta.url), 'utf8');
  assert.match(css, /prefers-reduced-motion: no-preference\\) \\{\\s*@view-transition \\{ navigation: auto; \\}/);
  assert.doesNotMatch(css, /\\.nav a[^{]*\\{[^}]*display: none/);
});
'''.replace('\n',nl)
wr(p,s)
