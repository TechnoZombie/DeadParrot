let bearerToken = "";
let settings = {};
let audioFormatRequest = 0;
const messageStates = new WeakMap();
const SUCCESS_MESSAGE_DURATION_MS = 4000;
const optionIds = ["spyMode", "markerMode", "keepRecordings", "printSettings",
  "openOSRecordingSettings", "easterEgg", "darkMode"];

async function request(path, method = "GET", body = null, contentType = null) {
  const headers = {};
  const options = { method, headers };
  if (bearerToken) headers.Authorization = `Bearer ${bearerToken}`;
  if (body !== null) {
    headers["Content-Type"] = contentType || "application/json";
    options.body = body;
  }
  const url = new URL(path.replace(/^\/+/, ""), new URL(".", window.location.href));
  const response = await fetch(url, options);
  const text = await response.text();
  const responseType = response.headers.get("Content-Type") || "";
  if (!response.ok) {
    if (responseType.includes("text/html") || /^\s*<!doctype html/i.test(text)) {
      throw new Error(`API request ${url.pathname} returned an HTML error page. Open this page from the running DeadParrot service.`);
    }
    throw new Error(text || `HTTP ${response.status}`);
  }
  if (!responseType.includes("application/json")) {
    throw new Error(`API request ${url.pathname} returned an unexpected response.`);
  }
  try { return JSON.parse(text); }
  catch { throw new Error(`API request ${url.pathname} returned invalid JSON.`); }
}

function setDeviceOptions(selector, devices, selectedDevice) {
  const select = document.querySelector(selector);
  select.replaceChildren(new Option("System Default", ""));
  for (const device of devices) select.add(new Option(device, device));
  select.value = selectedDevice || "";
}

async function refreshAudioFormats(savedAudioFormat = null) {
  const requestId = ++audioFormatRequest;
  const select = document.querySelector("#audio-format");
  const inputDevice = document.querySelector("#input-device").value;
  const outputDevice = document.querySelector("#output-device").value;
  const currentFormat = select.value;
  select.disabled = true;
  try {
    const query = new URLSearchParams({ input: inputDevice, output: outputDevice });
    const result = await request(`api/audio-formats?${query}`);
    if (requestId !== audioFormatRequest) return;
    select.replaceChildren(...result.audioFormats.map(format => new Option(format, format)));
    if (result.audioFormats.includes(currentFormat)) {
      select.value = currentFormat;
    } else if (savedAudioFormat && result.audioFormats.includes(savedAudioFormat)) {
      select.value = savedAudioFormat;
    } else if (result.audioFormats.length > 0) {
      select.selectedIndex = 0;
    }
  } catch (error) {
    if (requestId === audioFormatRequest) setMessage("#device-message", error.message, true);
  } finally {
    if (requestId === audioFormatRequest) select.disabled = false;
  }
}

function updateStatus(status) {
  const state = status.state || "UNKNOWN";
  const active = status.active;
  const failed = state === "FAILED";
  document.querySelector("#header-state").textContent = state;
  document.querySelector("#status").textContent = `Status: ${state}`;
  document.querySelector("#status-description").textContent =
    failed ? (status.error || "Startup failed") : active ? "Repeater active" : "Repeater stopped";
  document.querySelector("#footer-status").textContent = `Status: ${state}`;
  document.querySelector("#recording-status").textContent = active ? "Active" : "Idle";
  document.querySelector("#listener-status").textContent = active ? "Active" : "Idle";
  for (const selector of ["#state-dot", "#status-dot"]) {
    const dot = document.querySelector(selector);
    dot.classList.toggle("running", active && !failed);
    dot.classList.toggle("failed", failed);
  }
  document.querySelector("#start").disabled = active;
  document.querySelector("#stop").disabled = !active;
}

async function refreshStatus() {
  try { updateStatus(await request("api/status")); }
  catch (error) {
    document.querySelector("#header-state").textContent = "OFFLINE";
    document.querySelector("#status").textContent = `Status: ${error.message}`;
    document.querySelector("#status-description").textContent = "Service unavailable";
    document.querySelector("#footer-status").textContent = "Status: OFFLINE";
    document.querySelector("#state-dot").classList.remove("running");
    document.querySelector("#status-dot").classList.remove("running");
  }
}

async function refreshDevices() {
  try {
    const devices = await request("api/devices");
    setDeviceOptions("#input-device", devices.inputDevices, devices.selectedInputDevice);
    setDeviceOptions("#output-device", devices.outputDevices, devices.selectedOutputDevice);
    await refreshAudioFormats(devices.selectedAudioFormat);
  } catch (error) { setMessage("#device-message", error.message, true); }
}

async function refreshSettings() {
  try {
    settings = await request("api/settings");
    for (const id of optionIds) document.querySelector(`#${id}`).checked = Boolean(settings[id]);
    document.documentElement.classList.toggle("light", !settings.darkMode);
  } catch (error) { setMessage("#options-message", error.message, true); }
}

async function refreshLogs() {
  const consoleElement = document.querySelector("#console");
  const atBottom = consoleElement.scrollHeight - consoleElement.scrollTop - consoleElement.clientHeight < 30;
  try {
    const result = await request("api/logs");
    consoleElement.textContent = result.entries.join("\n");
    if (atBottom) consoleElement.scrollTop = consoleElement.scrollHeight;
    document.querySelector("#console-state").textContent = "Live log";
  } catch (error) { document.querySelector("#console-state").textContent = error.message; }
}

function setMessage(selector, message, error = false, durationMs = 0) {
  const element = document.querySelector(selector);
  let state = messageStates.get(element);
  if (!state) {
    state = { defaultText: element.textContent, timeout: null };
    messageStates.set(element, state);
  }
  if (state.timeout !== null) {
    clearTimeout(state.timeout);
    state.timeout = null;
  }
  element.textContent = message;
  element.classList.toggle("warning", error);
  if (durationMs > 0) {
    state.timeout = window.setTimeout(() => {
      element.textContent = state.defaultText;
      element.classList.remove("warning");
      state.timeout = null;
    }, durationMs);
  }
}

async function runAction(path, messageTarget, successMessage) {
  try {
    await request(path, "POST", "{}");
    setMessage(messageTarget, successMessage);
  } catch (error) { setMessage(messageTarget, error.message, true); }
  refreshStatus();
  refreshLogs();
}

document.querySelector("#start").addEventListener("click", async () => {
  await runAction("api/start", "#message", "Start requested.");
});
document.querySelector("#stop").addEventListener("click", async () => {
  await runAction("api/stop", "#message", "Stop requested.");
});

document.querySelector("#save-devices").addEventListener("click", async () => {
  const form = new URLSearchParams({
    input: document.querySelector("#input-device").value,
    output: document.querySelector("#output-device").value,
    format: document.querySelector("#audio-format").value
  });
  try {
    await request("api/audio-devices", "POST", form.toString(), "application/x-www-form-urlencoded");
    setMessage("#device-message", "Audio selection saved. Start the repeater to apply it.",
      false, SUCCESS_MESSAGE_DURATION_MS);
  } catch (error) { setMessage("#device-message", error.message, true); }
});

document.querySelector("#input-device").addEventListener("change", () => refreshAudioFormats());
document.querySelector("#output-device").addEventListener("change", () => refreshAudioFormats());

document.querySelector("#save-options").addEventListener("click", async () => {
  const values = {};
  for (const id of optionIds) values[id] = String(document.querySelector(`#${id}`).checked);
  const form = new URLSearchParams(values);
  try {
    await request("api/settings", "POST", form.toString(), "application/x-www-form-urlencoded");
    await refreshSettings();
    setMessage("#options-message", "Options saved. Mode changes take effect after restarting the repeater.",
      false, SUCCESS_MESSAGE_DURATION_MS);
    await refreshLogs();
  } catch (error) { setMessage("#options-message", error.message, true); }
});

document.querySelector("#probe").addEventListener("click", () => {
  runAction("api/audio/probe", "#tools-message", "Audio probe started; see Console Output.");
});
document.querySelector("#probe-secondary").addEventListener("click", () => {
  runAction("api/audio/probe", "#tools-message", "Audio probe started; see Console Output.");
});
document.querySelector("#playback-settings").addEventListener("click", () => {
  runAction("api/audio/playback-settings", "#tools-message", "Playback settings opened on the service computer.");
});
document.querySelector("#playback-secondary").addEventListener("click", () => {
  runAction("api/audio/playback-settings", "#tools-message", "Playback settings opened on the service computer.");
});
document.querySelector("#recording-settings").addEventListener("click", () => {
  runAction("api/audio/recording-settings", "#tools-message", "Recording settings opened on the service computer.");
});
document.querySelector("#recording-secondary").addEventListener("click", () => {
  runAction("api/audio/recording-settings", "#tools-message", "Recording settings opened on the service computer.");
});

document.querySelector("#clear-console").addEventListener("click", async () => {
  try {
    await request("api/logs/clear", "POST", "{}");
    document.querySelector("#console").textContent = "";
    document.querySelector("#console-state").textContent = "Console cleared";
  } catch (error) { document.querySelector("#console-state").textContent = error.message; }
});

document.querySelector("#apply-token").addEventListener("click", async () => {
  bearerToken = document.querySelector("#token").value;
  document.querySelector("#token").value = "";
  await Promise.all([refreshStatus(), refreshDevices(), refreshSettings(), refreshLogs()]);
  setMessage("#auth-message", "Token applied to this page session.");
});

refreshStatus();
refreshDevices();
refreshSettings();
refreshLogs();
setInterval(refreshStatus, 1500);
setInterval(refreshLogs, 2000);
