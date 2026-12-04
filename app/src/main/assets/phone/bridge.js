// window.wall for the desktop's gate page, answered by GateActivity. The desktop's
// preload.js exposes the same names over IPC, so gate.js runs unchanged.
(function () {
  const call = (method, arg) => Promise.resolve().then(() =>
    JSON.parse(window.WallNative.call(method, JSON.stringify(arg === undefined ? null : arg))));
  window.wall = {
    gateConfig: () => call('gateConfig'),
    gateClose: () => call('gateClose'),
    gateSuccess: (site) => call('gateSuccess', site),
    gateDoor: () => call('gateDoor'),
    setSettings: (patch) => call('setSettings', patch),
  };
})();
