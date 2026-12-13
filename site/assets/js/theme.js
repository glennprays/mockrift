// Dark by default; the toggle stores the choice in localStorage. The <head> script applies it before first paint.
(function () {
  var KEY = "mockrift.site.theme";
  var root = document.documentElement;
  var buttons = document.querySelectorAll("[data-theme-toggle]");
  function sync() {
    var light = root.dataset.theme === "light";
    buttons.forEach(function (b) {
      b.setAttribute("aria-pressed", String(light));
      b.textContent = light ? "Dark theme" : "Light theme";
    });
  }
  buttons.forEach(function (b) {
    b.addEventListener("click", function () {
      var light = root.dataset.theme !== "light";
      if (light) root.dataset.theme = "light";
      else delete root.dataset.theme;
      try { localStorage.setItem(KEY, light ? "light" : "dark"); } catch (e) {}
      sync();
    });
  });
  sync();
})();
