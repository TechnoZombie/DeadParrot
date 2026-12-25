const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "web", "app.js"), "utf8");
const startup = source.lastIndexOf("\nrefreshStatus();");
assert.notEqual(startup, -1, "Browser startup calls must be present");

function createPage() {
  const elements = new Map();
  const posts = [];
  const pending = [];
  let gain;
  let failStream = false;

  function element(selector) {
    if (!elements.has(selector)) {
      const attributes = new Map();
      elements.set(selector, {
        checked: false, disabled: false, value: "", textContent: "", style: {}, listeners: {},
        classList: { toggle() {}, remove() {} },
        setAttribute: (name, value) => attributes.set(name, value),
        getAttribute: name => attributes.get(name),
        addEventListener(type, listener) { this.listeners[type] = listener; }
      });
    }
    return elements.get(selector);
  }

  class AudioContext {
    constructor() { this.sampleRate = 48000; this.state = "running"; this.destination = {}; }
    async resume() {}
    async close() { this.state = "closed"; }
    createGain() { gain = { gain: { value: 1 }, connect() {}, disconnect() {} }; return gain; }
    createScriptProcessor() { return { connect() {}, disconnect() {} }; }
  }

  const json = value => ({
    ok: true, headers: { get: () => "application/json" }, text: async () => JSON.stringify(value)
  });
  const context = vm.createContext({
    document: { querySelector: element },
    window: { AudioContext, location: { href: "http://localhost/" } },
    URL, URLSearchParams, AbortController, Uint8Array, Float32Array, DataView, setTimeout, clearTimeout,
    fetch: async (url, options = {}) => {
      if (url.pathname.endsWith("/audio/live")) {
        if (failStream) return { ok: false, text: async () => "Stream rejected" };
        let finishRead;
        let reads = 0;
        return { ok: true, body: { getReader: () => ({
          read: () => ++reads === 1
            ? Promise.resolve({ value: Uint8Array.from(Buffer.from("DPAUD001")), done: false })
            : new Promise(resolve => { finishRead = resolve; }),
          cancel: async () => { if (finishRead) finishRead({ done: true }); }
        }) } };
      }
      if (url.pathname.endsWith("/monitor-volume")) {
        posts.push(options.body);
        return new Promise(resolve => pending.push(resolve));
      }
      throw new Error(`Unexpected request: ${url}`);
    }
  });
  vm.runInContext(source.slice(0, startup), context);

  return {
    element, posts,
    status(volume, active = true, monitoring = true) {
      vm.runInContext(`updateStatus({active:${active},liveMonitorEnabled:${monitoring},state:"RUNNING",hostMonitorVolume:${volume}})`, context);
    },
    selectRemote(remote) {
      const toggle = element("#listen-live-audio");
      toggle.checked = remote;
      toggle.listeners.change({ currentTarget: toggle });
    },
    adjust(volume) {
      const slider = element("#monitor-volume");
      slider.value = String(volume);
      slider.listeners.input({ currentTarget: slider });
    },
    completeHostSave(volume) { pending.shift()(json({ hostVolume: volume })); },
    gain: () => gain,
    failStream() { failStream = true; }
  };
}

const tick = () => new Promise(resolve => setImmediate(resolve));

test("the switch selects an independent host or remote volume", async () => {
  const page = createPage();
  page.status(70);
  assert.equal(page.element("#monitor-volume").value, 70);
  page.adjust(40);
  page.selectRemote(true);
  await tick();
  assert.equal(page.element("#monitor-volume-label").textContent, "Remote volume");
  assert.equal(page.element("#monitor-volume").value, 100);
  page.adjust(23);
  assert.equal(page.gain().gain.value, 0.23);
  assert.deepEqual(page.posts, ["volume=40"]);
  page.completeHostSave(40);
  await tick();
  page.status(55);
  assert.equal(page.element("#monitor-volume").value, "23");
  page.selectRemote(false);
  await tick();
  assert.equal(page.element("#monitor-volume-label").textContent, "Host volume");
  assert.equal(page.element("#monitor-volume").value, 55);
  page.selectRemote(true);
  await tick();
  assert.equal(page.element("#monitor-volume").value, 23);
  assert.equal(page.gain().gain.value, 0.23);
  page.status(55, false, false);
  await tick();
  assert.equal(page.element("#monitor-volume-label").textContent, "Host volume");
  assert.equal(page.element("#monitor-volume").value, 55);
});

test("a failed remote stream returns the slider to host volume", async () => {
  const page = createPage();
  page.status(65);
  page.failStream();
  page.selectRemote(true);
  await tick();
  assert.equal(page.element("#listen-live-audio").checked, false);
  assert.equal(page.element("#monitor-volume-label").textContent, "Host volume");
  assert.equal(page.element("#monitor-volume").value, 65);
  assert.equal(page.element("#live-audio-status").textContent, "Stream rejected");
});
