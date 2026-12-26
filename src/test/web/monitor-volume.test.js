const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "main", "resources", "web", "app.js"), "utf8");
const startup = source.lastIndexOf("\nrefreshStatus();");
assert.notEqual(startup, -1, "Browser startup calls must be present");

function createPage(initialRemote = false) {
  const elements = new Map();
  const posts = [];
  const pending = [];
  const errors = [];
  let gain;
  let failStream = false;
  let failMonitor = false;
  let failAction = false;
  let streamRequests = 0;
  let serverStatus = null;
  let cancelGate = null;

  function element(selector) {
    if (!elements.has(selector)) {
      const attributes = new Map();
      const classes = new Set();
      elements.set(selector, {
        checked: false, disabled: false, value: "", textContent: "", style: {}, listeners: {},
        classList: {
          toggle(name, enabled) { if (enabled) classes.add(name); else classes.delete(name); },
          remove(name) { classes.delete(name); },
          contains(name) { return classes.has(name); }
        },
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
  const rejected = message => ({
    ok: false, headers: { get: () => "text/plain" }, text: async () => message
  });
  const context = vm.createContext({
    document: { querySelector: element },
    window: { AudioContext, location: { href: "http://localhost/" } },
    console: { error: (...args) => errors.push(args) },
    URL, URLSearchParams, AbortController, Uint8Array, Float32Array, DataView, setTimeout, clearTimeout,
    fetch: async (url, options = {}) => {
      if (url.pathname.endsWith("/audio/live")) {
        streamRequests++;
        if (failStream) return { ok: false, text: async () => "Stream rejected" };
        let finishRead;
        let reads = 0;
        return { ok: true, body: { getReader: () => ({
          read: () => ++reads === 1
            ? Promise.resolve({ value: Uint8Array.from(Buffer.from("DPAUD002")), done: false })
            : new Promise(resolve => { finishRead = resolve; }),
          cancel: async () => {
            if (cancelGate) await cancelGate;
            if (finishRead) finishRead({ done: true });
          }
        }) } };
      }
      if (url.pathname.endsWith("/monitor-volume")) {
        posts.push(options.body);
        return new Promise(resolve => pending.push(resolve));
      }
      if (serverStatus && url.pathname.endsWith("/audio/live-monitor")) {
        if (failMonitor) return rejected("Monitor rejected");
        serverStatus.liveMonitorEnabled = new URLSearchParams(options.body).get("enabled") === "true";
        serverStatus.active = serverStatus.liveMonitorEnabled;
        return json({});
      }
      if (failAction && (url.pathname.endsWith("/start") || url.pathname.endsWith("/stop"))) {
        return rejected("Action rejected");
      }
      if (serverStatus && url.pathname.endsWith("/status")) return json(serverStatus);
      throw new Error(`Unexpected request: ${url}`);
    }
  });
  element("#listen-live-audio").checked = initialRemote;
  vm.runInContext(source.slice(0, startup), context);

  return {
    element, posts, errors,
    status(volume, active = true, monitoring = true) {
      vm.runInContext(`updateStatus({active:${active},liveMonitorEnabled:${monitoring},state:"RUNNING",hostMonitorVolume:${volume}})`, context);
    },
    updateStatus(status) { context.testStatus = status; vm.runInContext("updateStatus(testStatus)", context); },
    refreshStatus() { return vm.runInContext("refreshStatus()", context); },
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
    failHostSave() { pending.shift()(rejected("Volume rejected")); },
    gain: () => gain,
    failStream() { failStream = true; },
    failMonitor() { failMonitor = true; },
    failAction() { failAction = true; },
    streamRequests: () => streamRequests,
    enableMonitorRequests() {
      serverStatus = { active: false, liveMonitorEnabled: false, state: "STOPPED" };
    },
    toggleMonitor() {
      const button = element("#live-monitor-enabled");
      const event = { currentTarget: button };
      const result = button.listeners.click(event);
      event.currentTarget = null;
      return result;
    },
    delayCancellation() { cancelGate = new Promise(resolve => { this.releaseCancellation = resolve; }); }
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
  assert.equal(page.element("#listen-live-audio").checked, true);
  assert.equal(page.element("#monitor-volume-label").textContent, "Remote volume");
  assert.equal(page.element("#monitor-volume").value, 23);
});

test("monitoring preserves the chosen target and reconnects remote audio", async () => {
  const page = createPage(true);
  page.enableMonitorRequests();
  page.status(70, false, false);
  await page.toggleMonitor();
  await tick();
  assert.equal(page.streamRequests(), 1);
  page.selectRemote(false);
  await tick();
  page.selectRemote(true);
  await tick();
  assert.equal(page.streamRequests(), 2);
  await page.toggleMonitor();
  await tick();
  assert.equal(page.element("#listen-live-audio").checked, true);
  assert.equal(page.element("#monitor-volume-label").textContent, "Remote volume");
  await page.toggleMonitor();
  await tick();
  assert.equal(page.streamRequests(), 3);
  await page.toggleMonitor();
  await tick();
  assert.equal(page.element("#listen-live-audio").checked, true);
  await page.toggleMonitor();
  await tick();
  page.selectRemote(false);
  await tick();
  await page.toggleMonitor();
  await tick();
  await page.toggleMonitor();
  await tick();
  assert.equal(page.element("#listen-live-audio").checked, false);
  assert.equal(page.streamRequests(), 4);
});

test("re-enabling monitoring waits for the previous stream to close", async () => {
  const page = createPage(true);
  page.enableMonitorRequests();
  page.status(70, false, false);
  await page.toggleMonitor();
  await tick();
  page.delayCancellation();
  await page.toggleMonitor();
  await tick();
  const restart = page.toggleMonitor();
  await tick();
  assert.equal(page.streamRequests(), 1);
  page.releaseCancellation();
  await restart;
  await tick();
  assert.equal(page.streamRequests(), 2);
  assert.equal(page.element("#listen-live-audio").checked, true);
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
  assert.equal(page.errors[0][0], "Remote audio failed:");
  assert.equal(page.errors[0][1].message, "Stream rejected");
});

test("monitor and volume failures are logged", async () => {
  const page = createPage();
  page.enableMonitorRequests();
  page.failMonitor();
  await page.toggleMonitor();
  assert.equal(page.errors[0][0], "Monitor setting not saved:");
  assert.equal(page.errors[0][1].message, "Monitor rejected");

  page.adjust(40);
  page.failHostSave();
  await tick();
  assert.equal(page.errors[1][0], "Host volume not saved:");
  assert.equal(page.errors[1][1].message, "Volume rejected");
});

test("start and stop failures are logged", async () => {
  const page = createPage();
  page.enableMonitorRequests();
  page.failAction();
  await page.element("#start").listeners.click();
  await page.element("#stop").listeners.click();
  assert.equal(page.errors[0][0], "Action api/start failed:");
  assert.equal(page.errors[0][1].message, "Action rejected");
  assert.equal(page.errors[1][0], "Action api/stop failed:");
  assert.equal(page.errors[1][1].message, "Action rejected");
});

test("status lights distinguish service, monitoring, and recording", async () => {
  const page = createPage();
  function check(name, text, color) {
    assert.equal(page.element(`#${name}-status`).textContent, text);
    assert.equal(page.element(`#${name}-dot`).classList.contains("running"), color === "green");
    assert.equal(page.element(`#${name}-dot`).classList.contains("failed"), color === "red");
  }
  page.updateStatus({ state: "STOPPED", active: false });
  check("service", "On", "green");
  check("monitor", "Off", "red");
  check("capture", "Off", "red");
  page.updateStatus({ state: "RUNNING", active: true, liveMonitorEnabled: true });
  check("monitor", "On", "green");
  check("capture", "Off", "red");
  page.updateStatus({ state: "RUNNING", active: true, recordingEnabled: true });
  check("monitor", "Off", "red");
  check("capture", "Idle", "amber");
  page.updateStatus({ state: "RUNNING", active: true, liveMonitorEnabled: true, recordingEnabled: true, recording: true });
  check("monitor", "On", "green");
  check("capture", "Recording", "green");
  page.updateStatus({ state: "FAILED", active: false, liveMonitorEnabled: true, recordingEnabled: true, recording: true });
  check("service", "On", "green");
  check("monitor", "Off", "red");
  check("capture", "Off", "red");
  await page.refreshStatus();
  check("service", "Off", "red");
  check("monitor", "Off", "red");
  check("capture", "Off", "red");
});
