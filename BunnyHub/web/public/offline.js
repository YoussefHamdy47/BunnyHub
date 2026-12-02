(function () {
  try {
    if (localStorage.getItem("theme") === "light") document.documentElement.dataset.theme = "light";
  } catch {}
  function again() {
    location.reload();
  }
  // A site that's down for a moment fires no event, so it is asked as well.
  function ask() {
    fetch("/healthz", { cache: "no-store" }).then(
      function (r) {
        if (r.ok) again();
      },
      function () {},
    );
  }
  addEventListener("online", ask);
  setInterval(ask, 10000 + Math.random() * 5000);
  addEventListener("DOMContentLoaded", function () {
    document.getElementById("again").addEventListener("click", again);
  });
})();
