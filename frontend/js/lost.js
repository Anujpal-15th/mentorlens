// The page for addresses that do not exist.
import { renderTopBar } from './ui.js';
import { illustration } from './graphics.js';

renderTopBar();
// <base> would send the skip link to the home page.
document.querySelector('.skip-link').href = `${location.pathname}${location.search}#main`;
document.getElementById('lost').prepend(illustration('error'));
