// Applies the saved theme before the page paints (no flash). Dark is the default; the choice lives in
// localStorage only (section 8.2: the public host sets no cookies). Loaded with the page's CSP nonce.
(function () {
  var theme = "dark";
  try {
    var saved = localStorage.getItem("theme");
    if (saved === "light" || saved === "dark") theme = saved;
  } catch (e) {}
  var root = document.documentElement;
  root.classList.toggle("dark", theme === "dark");
  root.style.colorScheme = theme;
})();
