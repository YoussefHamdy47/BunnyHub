// Kill switch for the service worker. Copy it over public/sw.js and deploy: browsers keep an old worker even when its
// file is gone, so it has to be replaced by one that removes itself. Take the register() call out of
// src/components/site/offline.tsx in the same deploy, and leave this in place for a few months.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches
      .keys()
      .then((all) => Promise.all(all.map((k) => caches.delete(k))))
      .then(() => self.registration.unregister()),
  );
});
