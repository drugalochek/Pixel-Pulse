// Минимальный service worker: нужен, чтобы панель можно было «установить» как приложение.
// Данные не кэшируются — панель всегда показывает актуальное состояние.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (e) => e.waitUntil(self.clients.claim()));
self.addEventListener("fetch", () => {});
