const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "web", "app.js"), "utf8");
const startup = source.lastIndexOf("\nrefreshStatus();");

test("audio controls appear only in the top menu", () => {
  const html = fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "web", "index.html"), "utf8");
  assert.doesNotMatch(html, />Audio Controls</);
  assert.doesNotMatch(html, /id="(?:probe|playback|recording)-secondary"/);
  assert.match(html, /id="probe"/);
  assert.match(html, /id="playback-settings"/);
  assert.match(html, /id="recording-settings"/);
});

function createPage() {
  const elements = new Map();
  const posts = [];
  let reject = false;
  let rejectSettingsLoad = false;
  const values = {
    spyMode: false, markerMode: false, keepRecordings: true, printSettings: true, darkMode: true,
    openOSRecordingSettings: false, easterEgg: false, playMarker: false,
    soundDetectionSensitivity: 5000, silenceThreshold: 500, silenceDurationMs: 1500,
    maxRecordingTimeMs: 180000, markerTime: 300000, customMarker: false, recordingDestination: "Desktop"
  };
  values.defaults = { ...values };
  function element(selector) {
    if (!elements.has(selector)) {
      const mockElement = Object.assign(new EventTarget(), {
        checked: false, disabled: false, value: "", textContent: "", files: [], listeners: {},
        classList: { toggle() {}, remove() {} },
        addEventListener(type, listener) {
          this.listeners[type] = listener;
          EventTarget.prototype.addEventListener.call(this, type, event => {
            this.lastEventResult = listener(event);
          });
        },
        querySelector() { return element("#save-settings"); },
        showModal() { this.open = true; }, close() { this.open = false; }
      });
      elements.set(selector, mockElement);
    }
    return elements.get(selector);
  }
  const context = vm.createContext({
    document: { querySelector: element, documentElement: { classList: { toggle() {} } } },
    window: { location: { href: "http://localhost/" }, setTimeout, clearTimeout },
    URL, URLSearchParams, Uint8Array, Float32Array, DataView, AbortController, setTimeout, clearTimeout,
    btoa: binary => Buffer.from(binary, "binary").toString("base64"),
    fetch: async (url, options) => {
      if (options.method === "POST") {
        posts.push(new URLSearchParams(options.body));
        if (reject) return { ok: false, headers: { get: () => "text/plain" }, text: async () => "Invalid marker" };
      }
      if (options.method === "GET" && rejectSettingsLoad) {
        return { ok: false, headers: { get: () => "text/plain" }, text: async () => "Settings unavailable" };
      }
      return { ok: true, headers: { get: () => "application/json" }, text: async () => JSON.stringify(values) };
    }
  });
  vm.runInContext(source.slice(0, startup), context);
  return {
    element, posts,
    reject() { reject = true; },
    rejectSettingsLoad() { rejectSettingsLoad = true; }
  };
}

test("settings button is re-enabled after real click dispatch and can reopen after cancel", async () => {
  const page = createPage();
  const open = page.element("#open-settings");
  open.dispatchEvent(new Event("click"));
  assert.equal(open.disabled, true);
  await open.lastEventResult;
  assert.equal(open.disabled, false);
  page.element("#cancel-settings").dispatchEvent(new Event("click"));
  assert.equal(page.element("#settings-dialog").open, false);
  open.dispatchEvent(new Event("click"));
  await open.lastEventResult;
  assert.equal(open.disabled, false);
  assert.equal(page.element("#settings-dialog").open, true);
});

test("settings button is re-enabled when loading settings fails", async () => {
  const page = createPage();
  page.rejectSettingsLoad();
  const open = page.element("#open-settings");
  open.dispatchEvent(new Event("click"));
  await open.lastEventResult;
  assert.equal(open.disabled, false);
  assert.equal(page.element("#options-message").textContent, "Settings unavailable");
});

test("settings open with defaults, cancel without saving, and upload only on save", async () => {
  const page = createPage();
  const open = page.element("#open-settings");
  await open.listeners.click({ currentTarget: open });
  assert.equal(page.element("#settings-dialog").open, true);
  assert.equal(page.element("#recording-destination").textContent, "Desktop");
  assert.equal(page.element('[data-default="markerTime"]').textContent, "Default: 300000");
  page.element("#soundDetectionSensitivity").value = "1200";
  page.element("#cancel-settings").listeners.click();
  assert.equal(page.element("#settings-dialog").open, false);
  assert.equal(page.posts.length, 0);

  await open.listeners.click({ currentTarget: open });
  assert.equal(page.element("#soundDetectionSensitivity").value, 5000);
  page.element("#soundDetectionSensitivity").value = "1200";
  page.element("#marker-file").files = [{
    size: 3, arrayBuffer: async () => Uint8Array.from([1, 2, 3]).buffer
  }];
  const form = page.element("#settings-form");
  await form.listeners.submit({ preventDefault() {}, currentTarget: form });
  assert.equal(page.posts.length, 1);
  assert.equal(page.posts[0].get("soundDetectionSensitivity"), "1200");
  assert.equal(page.posts[0].get("markerAudio"), "AQID");
  assert.equal(page.posts[0].has("webPort"), false);
  assert.equal(page.posts[0].has("spyMode"), false);
  assert.equal(page.element("#settings-dialog").open, false);
});

test("save errors keep the settings dialog open", async () => {
  const page = createPage();
  const open = page.element("#open-settings");
  await open.listeners.click({ currentTarget: open });
  page.reject();
  const form = page.element("#settings-form");
  await form.listeners.submit({ preventDefault() {}, currentTarget: form });
  assert.equal(page.element("#settings-dialog").open, true);
  assert.equal(page.element("#settings-message").textContent, "Invalid marker");
  assert.equal(page.element("#cancel-settings").disabled, false);
});
