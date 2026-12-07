// Mínimo para que Chrome permita instalar la app. Todo se pide siempre a internet
// (así la lista de cámaras y la página están siempre al día).
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", e => e.waitUntil(self.clients.claim()));
self.addEventListener("fetch", () => {});
