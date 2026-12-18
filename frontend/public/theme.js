// Runs before the page is drawn, so a dark theme does not flash light first. A file rather than an
// inline script, because the Content Security Policy allows scripts only from this site.
(function () {
  var stored = null;
  try {
    stored = localStorage.getItem('veyra.theme');
  } catch (e) {
    // Storage can be blocked; the system setting then decides.
  }
  var dark = stored === 'dark' || (stored !== 'light' && window.matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.classList.toggle('dark', dark);
})();
