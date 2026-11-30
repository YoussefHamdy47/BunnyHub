// BunnyNexus public site. Optional: every page works without it (section 12). Shows end times in the visitor's own
// time zone as a tooltip on each <time> element the server rendered in UTC.
(function () {
  "use strict";
  var times = document.querySelectorAll("time[datetime]");
  for (var i = 0; i < times.length; i++) {
    var t = times[i];
    var when = new Date(t.getAttribute("datetime"));
    if (isNaN(when.getTime())) continue;
    try {
      t.title = when.toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
    } catch (e) {
      t.title = when.toLocaleString();
    }
  }
})();
