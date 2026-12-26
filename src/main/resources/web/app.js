let bearerToken = "";
let settings = {};
let audioFormatRequest = 0;
let liveAudioAbort = null;
let liveAudioReader = null;
let liveAudioContext = null;
let liveAudioNode = null;
let liveAudioGain = null;
let liveAudioStopping = null;
let audioServiceActive = false;
let hostMonitorVolume = 100;
let remoteMonitorVolume = 100;
let pendingHostVolume = null;
let hostVolumeSaving = false;
let monitorLevelRequestPending = false;
let settingsSaving = false;
const messageStates = new WeakMap();
const SUCCESS_MESSAGE_DURATION_MS = 4000; // Temporary success-message duration.
const optionIds = ["spyMode", "markerMode", "keepRecordings"];
const settingsBooleanIds = ["printSettings", "darkMode", "openOSRecordingSettings", "easterEgg", "playMarker"];
const settingsNumberIds = ["soundDetectionSensitivity", "silenceThreshold", "silenceDurationMs",
  "maxRecordingTimeMs", "markerTime"];

/**
 * Sends an authenticated JSON or form request and returns the parsed JSON response.
 * @param {string} path API path relative to the current page.
 * @param {string} method HTTP method to use.
 * @param {string|null} body Optional request body.
 * @param {string|null} contentType Optional body content type.
 * @returns {Promise<object>} Parsed API response.
 */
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

/**
 * Populates a select element with available devices and restores a selection.
 * @param {string} selector CSS selector for the select element.
 * @param {string[]} devices Device names to offer.
 * @param {string|null} selectedDevice Device name that should be selected.
 */
function setDeviceOptions(selector, devices, selectedDevice) {
  const select = document.querySelector(selector);
  select.replaceChildren(new Option("System Default", ""));
  for (const device of devices) select.add(new Option(device, device));
  select.value = selectedDevice || "";
}

/**
 * Refreshes the audio format options for the currently selected devices.
 * @param {string|null} savedAudioFormat Audio format to restore after refresh.
 */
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

/**
 * Updates a named status label and its associated colored status dot.
 * @param {string} name Status element name.
 * @param {string} text Text to display.
 * @param {string} color Dot color state.
 */
function setStatusLight(name, text, color) {
  document.querySelector(`#${name}-status`).textContent = text;
  const dot = document.querySelector(`#${name}-dot`);
  dot.classList.toggle("running", color === "green");
  dot.classList.toggle("failed", color === "red");
}

/**
 * Applies the service status response to controls and status indicators.
 * @param {object} status Service status data.
 */
function updateStatus(status) {
  const state = status.state || "UNKNOWN";
  const active = status.active;
  audioServiceActive = active;
  const repeaterEnabled = Boolean(status.repeaterEnabled);
  const transitioning = state === "STARTING" || state === "STOPPING";
  const failed = state === "FAILED";
  document.querySelector("#header-state").textContent = state;
  setStatusLight("service", "On", "green");
  const monitoring = active && !failed && Boolean(status.liveMonitorEnabled);
  setStatusLight("monitor", monitoring ? "On" : "Off", monitoring ? "green" : "red");
  const recordingEnabled = active && !failed && Boolean(status.recordingEnabled);
  const recording = recordingEnabled && Boolean(status.recording);
  const recordingText = recording ? "Recording" : recordingEnabled ? "Idle" : "Off";
  setStatusLight("capture", recordingText, recording ? "green" : recordingEnabled ? "amber" : "red");
  document.querySelector("#footer-status").textContent = `Status: ${state}`;
  document.querySelector("#recording-status").textContent = recordingText;
  document.querySelector("#listener-status").textContent = status.listening ? "Active" : "Idle";
  const stateDot = document.querySelector("#state-dot");
  stateDot.classList.toggle("running", active && !failed);
  stateDot.classList.toggle("failed", failed);
  document.querySelector("#start").disabled = transitioning || repeaterEnabled;
  document.querySelector("#stop").disabled = transitioning || !repeaterEnabled;
  const liveMonitorEnabled = Boolean(status.liveMonitorEnabled);
  if (!hostVolumeSaving && Number.isInteger(status.hostMonitorVolume)) {
    hostMonitorVolume = status.hostMonitorVolume;
    if (!document.querySelector("#listen-live-audio").checked) updateMonitorVolumeControl();
  }
  const monitorButton = document.querySelector("#live-monitor-enabled");
  monitorButton.setAttribute("aria-pressed", String(liveMonitorEnabled));
  monitorButton.disabled = transitioning;
  const listenSwitch = document.querySelector("#listen-live-audio");
  listenSwitch.disabled = Boolean(liveAudioStopping) || !active || !liveMonitorEnabled;
  if ((!active || !liveMonitorEnabled) && liveAudioAbort) void stopBrowserAudio();
  if (!active || !liveMonitorEnabled) {
    updateMonitorLevel(0);
    setMessage("#monitor-meter-message", "");
  }
}

/**
 * Fetches and applies the current service status.
 */
async function refreshStatus() {
  try { updateStatus(await request("api/status")); }
  catch (error) {
    document.querySelector("#header-state").textContent = "OFFLINE";
    document.querySelector("#footer-status").textContent = "Status: OFFLINE";
    document.querySelector("#state-dot").classList.remove("running");
    setStatusLight("service", "Off", "red");
    setStatusLight("monitor", "Off", "red");
    setStatusLight("capture", "Off", "red");
    document.querySelector("#recording-status").textContent = "Off";
    document.querySelector("#listener-status").textContent = "Off";
    audioServiceActive = false;
    document.querySelector("#live-monitor-enabled").setAttribute("aria-pressed", "false");
    document.querySelector("#live-monitor-enabled").disabled = true;
    document.querySelector("#listen-live-audio").disabled = true;
    updateMonitorLevel(0);
    setMessage("#monitor-meter-message", "");
    if (liveAudioAbort) void stopBrowserAudio();
  }
}

/**
 * Combines two byte arrays into a newly allocated array.
 * @param {Uint8Array} left Bytes to place first.
 * @param {Uint8Array} right Bytes to append.
 * @returns {Uint8Array} Combined bytes.
 */
function appendBytes(left, right) {
  const combined = new Uint8Array(left.length + right.length);
  combined.set(left);
  combined.set(right, left.length);
  return combined;
}

/**
 * Reads an unsigned 32-bit integer encoded in little-endian format.
 * @param {Uint8Array} bytes Source byte array.
 * @param {number} offset Zero-based starting offset.
 * @returns {number} Decoded unsigned integer.
 */
function readLittleEndianInt(bytes, offset) {
  return (bytes[offset] | (bytes[offset + 1] << 8)
    | (bytes[offset + 2] << 16) | (bytes[offset + 3] << 24)) >>> 0;
}

/**
 * Reads and decodes the live audio stream, resamples it, and plays it in the browser.
 * @param {ReadableStreamDefaultReader} reader Stream reader for live audio packets.
 * @param {AudioContext} context Browser audio context used for playback.
 * @param {AbortSignal} signal Signal used to stop playback.
 */
async function consumeLiveAudio(reader, context, signal) {
  const ringLength = Math.max(context.sampleRate * 2, 192000);
  const leftRing = new Float32Array(ringLength);
  const rightRing = new Float32Array(ringLength);
  let readIndex = 0;
  let writeIndex = 0;
  let queued = 0;
  let fractionalIndex = 0;
  let inputSampleRate = context.sampleRate;
  let pending = new Uint8Array(0);
  let headerRead = false;
  let node = null;

  /**
   * Adds mono or stereo PCM samples to the playback ring buffers.
   * @param {Float32Array} samples PCM sample values.
   * @param {number} channels Number of audio channels.
   */
  function enqueue(samples, channels) {
    const frameCount = channels === 1 ? samples.length : samples.length / 2;
    for (let frame = 0; frame < frameCount; frame++) {
      if (queued === leftRing.length) {
        readIndex = (readIndex + 1) % leftRing.length;
        queued--;
      }
      if (channels === 1) {
        leftRing[writeIndex] = samples[frame];
        rightRing[writeIndex] = samples[frame];
      } else {
        leftRing[writeIndex] = samples[frame * 2];
        rightRing[writeIndex] = samples[frame * 2 + 1];
      }
      writeIndex = (writeIndex + 1) % leftRing.length;
      queued++;
    }
  }

  /**
   * Creates and connects the browser audio node that outputs buffered samples.
   */
  function createOutputNode() {
    node = context.createScriptProcessor(2048, 0, 2);
    const gain = context.createGain();
    gain.gain.value = remoteMonitorVolume / 100;
    node.onaudioprocess = event => {
      const output = event.outputBuffer;
      const channels = output.numberOfChannels;
      const channelData = Array.from({ length: channels }, (_, channel) => output.getChannelData(channel));
      for (let frame = 0; frame < output.length; frame++) {
        let left = 0;
        let right = 0;
        if (queued > 1) {
          const nextIndex = (readIndex + 1) % leftRing.length;
          left = leftRing[readIndex] + (leftRing[nextIndex] - leftRing[readIndex]) * fractionalIndex;
          right = rightRing[readIndex] + (rightRing[nextIndex] - rightRing[readIndex]) * fractionalIndex;
          fractionalIndex += inputSampleRate / context.sampleRate;
          const advance = Math.floor(fractionalIndex);
          if (advance > 0) {
            const consumed = Math.min(advance, queued - 1);
            readIndex = (readIndex + consumed) % leftRing.length;
            queued -= consumed;
            fractionalIndex -= consumed;
          }
        }
        channelData[0][frame] = left;
        channelData[1][frame] = right;
      }
    };
    node.connect(gain);
    gain.connect(context.destination);
    liveAudioNode = node;
    liveAudioGain = gain;
  }

  while (!signal.aborted) {
    const { value, done } = await reader.read();
    if (done || signal.aborted) return;
    pending = appendBytes(pending, value);

    if (!headerRead) {
      if (pending.length < 8) continue;
      const signature = String.fromCharCode(...pending.subarray(0, 8));
      if (signature !== "DPAUD002") throw new Error("Unrecognized live audio stream.");
      pending = pending.subarray(8);
      headerRead = true;
      createOutputNode();
    }

    while (pending.length >= 12) {
      const sampleRate = readLittleEndianInt(pending, 0);
      const channels = readLittleEndianInt(pending, 4);
      const payloadLength = readLittleEndianInt(pending, 8);
      if (sampleRate < 1 || (channels !== 1 && channels !== 2)
          || payloadLength > 1048576 || payloadLength % (2 * channels) !== 0) {
        throw new Error("Invalid live audio packet.");
      }
      if (pending.length < 12 + payloadLength) break;

      inputSampleRate = sampleRate;
      const frameCount = payloadLength / (2 * channels);
      const samples = new Float32Array(frameCount * channels);
      const view = new DataView(pending.buffer, pending.byteOffset + 12, payloadLength);
      for (let i = 0; i < samples.length; i++) {
        samples[i] = view.getInt16(i * 2, true) / 32768;
      }
      enqueue(samples, channels);
      pending = pending.subarray(12 + payloadLength);
    }
  }
}

/**
 * Stops browser live-audio playback and releases all playback resources.
 * @returns {Promise<void>} Promise that resolves after playback cleanup completes.
 */
function stopBrowserAudio() {
  if (liveAudioStopping) return liveAudioStopping;
  liveAudioStopping = Promise.resolve().then(async () => {
    const abort = liveAudioAbort;
    liveAudioAbort = null;
    const reader = liveAudioReader;
    liveAudioReader = null;
    const node = liveAudioNode;
    liveAudioNode = null;
    const gain = liveAudioGain;
    liveAudioGain = null;
    const context = liveAudioContext;
    liveAudioContext = null;
    const listenSwitch = document.querySelector("#listen-live-audio");
    listenSwitch.disabled = true;
    if (abort) abort.abort();
    if (node) {
      node.disconnect();
      node.onaudioprocess = null;
    }
    if (gain) gain.disconnect();
    if (reader) {
      try { await reader.cancel(); } catch { /* The aborted fetch may already have closed the stream. */ }
    }
    if (context && context.state !== "closed") {
      try { await context.close(); } catch { /* The browser may have closed the audio context already. */ }
    }
    liveAudioStopping = null;
    listenSwitch.disabled =
      !audioServiceActive || document.querySelector("#live-monitor-enabled").getAttribute("aria-pressed") !== "true";
  });
  return liveAudioStopping;
}

/**
 * Starts a browser audio context and streams remote live audio for playback.
 */
async function startBrowserAudio() {
  const abort = new AbortController();
  liveAudioAbort = abort;
  let streamError = null;
  try {
    const AudioContextClass = window.AudioContext || window.webkitAudioContext;
    if (!AudioContextClass) throw new Error("This browser does not support live audio playback.");
    const context = new AudioContextClass();
    liveAudioContext = context;
    await context.resume();
    if (abort.signal.aborted) return;

    const url = new URL("api/audio/live", new URL(".", window.location.href));
    const headers = {};
    if (bearerToken) headers.Authorization = `Bearer ${bearerToken}`;
    const response = await fetch(url, { headers, signal: abort.signal });
    if (!response.ok) {
      const message = await response.text();
      throw new Error(message || `HTTP ${response.status}`);
    }
    if (abort.signal.aborted) return;
    if (!response.body) throw new Error("This browser does not support streaming responses.");
    const reader = response.body.getReader();
    liveAudioReader = reader;
    await consumeLiveAudio(reader, context, abort.signal);
    if (!abort.signal.aborted) throw new Error("Live audio stream ended. Select Remote to reconnect.");
  } catch (error) {
    if (!abort.signal.aborted) streamError = error;
  } finally {
    if (liveAudioAbort === abort) await stopBrowserAudio();
  }
  if (streamError) {
    document.querySelector("#listen-live-audio").checked = false;
    updateMonitorVolumeControl();
    console.error("Remote audio failed:", streamError);
  }
}

/**
 * Refreshes the input, output, and audio format selections.
 */
async function refreshDevices() {
  try {
    const devices = await request("api/devices");
    setDeviceOptions("#input-device", devices.inputDevices, devices.selectedInputDevice);
    setDeviceOptions("#output-device", devices.outputDevices, devices.selectedOutputDevice);
    await refreshAudioFormats(devices.selectedAudioFormat);
  } catch (error) { setMessage("#device-message", error.message, true); }
}

/**
 * Loads settings for the main options panel and applies the page theme.
 */
async function refreshSettings() {
  try {
    settings = await request("api/settings");
    for (const id of optionIds) document.querySelector(`#${id}`).checked = Boolean(settings[id]);
    document.documentElement.classList.toggle("light", !settings.darkMode);
  } catch (error) { setMessage("#options-message", error.message, true); }
}

/**
 * Refreshes the console output and preserves the user's scroll position.
 */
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

/**
 * Displays a status or error message and optionally restores its default text later.
 * @param {string} selector CSS selector for the message element.
 * @param {string} message Text to display.
 * @param {boolean} error Whether to style the message as an error.
 * @param {number} durationMs Delay before restoring the default text, or zero to persist.
 */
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
    }, durationMs); // Temporary-message restore delay.
  }
}

/**
 * Executes a service POST action and refreshes status and log output afterward.
 * @param {string} path API path to call.
 * @param {string|null} messageTarget Optional message element selector.
 * @param {string} successMessage Message to show after success.
 */
async function runAction(path, messageTarget = null, successMessage = "") {
  try {
    await request(path, "POST", "{}");
    if (messageTarget) setMessage(messageTarget, successMessage);
  } catch (error) {
    if (messageTarget) setMessage(messageTarget, error.message, true);
    else console.error(`Action ${path} failed:`, error);
  }
  refreshStatus();
  refreshLogs();
}

document.querySelector("#start").addEventListener("click", async () => {
  await runAction("api/start");
});
document.querySelector("#stop").addEventListener("click", async () => {
  await runAction("api/stop");
});
document.querySelector("#live-monitor-enabled").addEventListener("click", async event => {
  const button = event.currentTarget;
  const enabled = button.getAttribute("aria-pressed") !== "true";
  const form = new URLSearchParams({ enabled: String(enabled) });
  button.disabled = true;
  try {
    await request("api/audio/live-monitor", "POST", form.toString(), "application/x-www-form-urlencoded");
    await refreshStatus();
    if (enabled && document.querySelector("#listen-live-audio").checked) {
      if (liveAudioStopping) await liveAudioStopping;
      if (audioServiceActive && button.getAttribute("aria-pressed") === "true" &&
          document.querySelector("#listen-live-audio").checked && !liveAudioAbort) {
        void startBrowserAudio();
      }
    }
  } catch (error) {
    console.error("Monitor setting not saved:", error);
    await refreshStatus();
  }
});
document.querySelector("#listen-live-audio").addEventListener("change", event => {
  updateMonitorVolumeControl();
  if (event.currentTarget.checked) {
    void startBrowserAudio();
  } else {
    void stopBrowserAudio();
  }
});

/**
 * Synchronizes the monitor volume label and slider with the selected volume source.
 */
function updateMonitorVolumeControl() {
  const remote = document.querySelector("#listen-live-audio").checked;
  const volume = remote ? remoteMonitorVolume : hostMonitorVolume;
  document.querySelector("#monitor-volume-label").textContent = remote ? "Remote volume" : "Host volume";
  document.querySelector("#monitor-volume").value = volume;
  document.querySelector("#monitor-volume-value").textContent = `${volume}%`;
}

/**
 * Updates the monitor level meter using a percentage from zero to 100.
 * @param {number} level Monitor level percentage.
 */
function updateMonitorLevel(level) {
  const value = Math.max(0, Math.min(100, level));
  const meter = document.querySelector("#monitor-level");
  meter.setAttribute("aria-valuenow", String(value));
  meter.setAttribute("aria-valuetext", value === 0 ? "Below -60 dBFS" : `${Math.round(value * .6 - 60)} dBFS`);
  document.querySelector("#monitor-level-fill").style.clipPath = `inset(0 ${100 - value}% 0 0)`;
}

/**
 * Fetches the current monitor level and updates the meter when polling is enabled.
 */
async function refreshMonitorLevel() {
  if (monitorLevelRequestPending || !audioServiceActive
      || document.querySelector("#live-monitor-enabled").getAttribute("aria-pressed") !== "true") return;
  monitorLevelRequestPending = true;
  try {
    const result = await request("api/audio/monitor-level");
    if (audioServiceActive && document.querySelector("#live-monitor-enabled").getAttribute("aria-pressed") === "true") {
      updateMonitorLevel(result.level);
      setMessage("#monitor-meter-message", "");
    }
  } catch (error) {
    updateMonitorLevel(0);
    if (audioServiceActive && document.querySelector("#live-monitor-enabled").getAttribute("aria-pressed") === "true") {
      setMessage("#monitor-meter-message", `Monitor level unavailable: ${error.message}`, true);
    }
  } finally {
    monitorLevelRequestPending = false;
  }
}

/**
 * Saves the latest pending host monitor volume and coalesces repeated save requests.
 */
async function saveHostMonitorVolume() {
  if (hostVolumeSaving) return;
  hostVolumeSaving = true;
  let failed = false;
  while (pendingHostVolume !== null) {
    const volume = pendingHostVolume;
    pendingHostVolume = null;
    try {
      await request("api/audio/monitor-volume", "POST", new URLSearchParams({ volume }).toString(),
        "application/x-www-form-urlencoded");
    } catch (error) {
      pendingHostVolume = null;
      console.error("Host volume not saved:", error);
      failed = true;
      break;
    }
  }
  hostVolumeSaving = false;
  if (failed) void refreshStatus();
}

document.querySelector("#monitor-volume").addEventListener("input", event => {
  const volume = Number(event.currentTarget.value);
  document.querySelector("#monitor-volume-value").textContent = `${volume}%`;
  if (document.querySelector("#listen-live-audio").checked) {
    remoteMonitorVolume = volume;
    if (liveAudioGain) liveAudioGain.gain.value = volume / 100;
  } else {
    hostMonitorVolume = volume;
    pendingHostVolume = volume;
    void saveHostMonitorVolume();
  }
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

document.querySelector("#open-settings").addEventListener("click", async event => {
  const button = event.currentTarget;
  button.disabled = true;
  try {
    const current = await request("api/settings");
    for (const id of settingsBooleanIds) document.querySelector(`#${id}`).checked = current[id];
    for (const id of settingsNumberIds) document.querySelector(`#${id}`).value = current[id];
    for (const id of [...settingsBooleanIds, ...settingsNumberIds]) {
      const value = current.defaults[id];
      document.querySelector(`[data-default="${id}"]`).textContent =
        `Default: ${typeof value === "boolean" ? (value ? "on" : "off") : value}`;
    }
    document.querySelector("#recording-destination").textContent = current.recordingDestination;
    document.querySelector("#marker-audio-status").textContent = current.customMarker ? "Custom sound" : "Bundled sound";
    document.querySelector("#marker-file").value = "";
    document.querySelector("#marker-default").checked = false;
    setMessage("#settings-message", "");
    document.querySelector("#settings-dialog").showModal();
  } catch (error) { setMessage("#options-message", error.message, true); }
  finally { button.disabled = false; }
});

document.querySelector("#marker-file").addEventListener("change", () => {
  if (document.querySelector("#marker-file").files.length) document.querySelector("#marker-default").checked = false;
});
document.querySelector("#marker-default").addEventListener("change", event => {
  if (event.currentTarget.checked) document.querySelector("#marker-file").value = "";
});
document.querySelector("#cancel-settings").addEventListener("click", () => {
  document.querySelector("#settings-dialog").close();
});
document.querySelector("#settings-dialog").addEventListener("cancel", event => {
  if (settingsSaving) event.preventDefault();
});
document.querySelector("#settings-form").addEventListener("submit", async event => {
  event.preventDefault();
  const formElement = event.currentTarget;
  const values = {};
  for (const id of settingsBooleanIds) values[id] = String(document.querySelector(`#${id}`).checked);
  for (const id of settingsNumberIds) values[id] = document.querySelector(`#${id}`).value;
  const file = document.querySelector("#marker-file").files[0];
  if (file && file.size > 10 * 1024 * 1024) {
    setMessage("#settings-message", "Marker WAV must be at most 10 MiB.", true);
    return;
  }
  const saveButton = formElement.querySelector('button[type="submit"]');
  settingsSaving = true;
  saveButton.disabled = true;
  document.querySelector("#cancel-settings").disabled = true;
  try {
    if (file) {
      const bytes = new Uint8Array(await file.arrayBuffer());
      let binary = "";
      for (let offset = 0; offset < bytes.length; offset += 8192) {
        binary += String.fromCharCode(...bytes.subarray(offset, offset + 8192));
      }
      values.markerAudio = btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
      if (!values.markerAudio) throw new Error("Select a non-empty PCM WAV file.");
    } else if (document.querySelector("#marker-default").checked) {
      values.markerAudio = "";
    }
    await request("api/settings", "POST", new URLSearchParams(values).toString(), "application/x-www-form-urlencoded");
    document.querySelector("#settings-dialog").close();
    await refreshSettings();
    setMessage("#options-message", "Settings saved.", false, SUCCESS_MESSAGE_DURATION_MS);
  } catch (error) { setMessage("#settings-message", error.message, true); }
  finally {
    settingsSaving = false;
    saveButton.disabled = false;
    document.querySelector("#cancel-settings").disabled = false;
  }
});

document.querySelector("#probe").addEventListener("click", () => {
  runAction("api/audio/probe", "#tools-message", "Audio probe started; see Console Output.");
});
document.querySelector("#playback-settings").addEventListener("click", () => {
  runAction("api/audio/playback-settings", "#tools-message", "Playback settings opened on the service computer.");
});
document.querySelector("#recording-settings").addEventListener("click", () => {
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

updateMonitorVolumeControl();
refreshStatus();
refreshDevices();
refreshSettings();
refreshLogs();
setInterval(refreshStatus, 1000); // Status light update frequency.
setInterval(refreshLogs, 2000); // Console log update frequency.
setInterval(refreshMonitorLevel, 100); // Monitor level update frequency.
