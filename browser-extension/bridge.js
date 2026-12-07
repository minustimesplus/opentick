// Runs on the OpenTick server the extension is connected to (registered by
// background.js once the user granted access to it). Lets the People view
// ask the extension to read a LinkedIn profile: for "Refresh from LinkedIn"
// and for people added by their LinkedIn URL alone.
//
// The page posts {source: "opentick-web", type, id, ...} to its own window;
// the answer comes back as {source: "opentick-extension", type, id, ...}.
// Only messages from this page itself are taken.
(function () {
  "use strict";
  if (globalThis.__openTickBridge) return;
  globalThis.__openTickBridge = true;

  const version = chrome.runtime.getManifest().version;
  // Visible to the page's own scripts, so it can tell the extension is there.
  document.documentElement.dataset.opentickLinkedin = version;

  function reply(id, type, payload) {
    window.postMessage({ source: "opentick-extension", type, id, ...payload }, location.origin);
  }

  window.addEventListener("message", async (event) => {
    if (event.source !== window || event.origin !== location.origin) return;
    const msg = event.data;
    if (!msg || msg.source !== "opentick-web" || typeof msg.id !== "string") return;
    if (msg.type === "linkedin-ping") {
      reply(msg.id, "linkedin-pong", { version });
      return;
    }
    if (msg.type !== "linkedin-read" || typeof msg.url !== "string") return;
    let result;
    try {
      result = await chrome.runtime.sendMessage({ type: "bridgeRead", url: msg.url });
    } catch (e) {
      result = { ok: false, kind: "extension", error: "The extension was updated. Reload this page." };
    }
    reply(msg.id, "linkedin-result", { result: result || { ok: false, kind: "extension", error: "No answer from the extension" } });
  });
})();
