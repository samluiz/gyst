// Runs before the app: resolves language and theme, and owns the loading and failure states.
(() => {
  const query = new URLSearchParams(location.search);
  const pick = (value, allowed) => (allowed.includes(value) ? value : null);
  const prefersLight = matchMedia("(prefers-color-scheme: light)").matches;
  const reducesMotion = matchMedia("(prefers-reduced-motion: reduce)");

  const language = pick(query.get("lang"), ["pt", "en"]) ?? (navigator.language.toLowerCase().startsWith("pt") ? "pt" : "en");
  const theme = pick(query.get("theme"), ["light", "dark"]) ?? (prefersLight ? "light" : "dark");
  const text = {
    pt: { title: "Gyst: demonstração com dados fictícios", loading: "Carregando a demonstração", failed: "Não foi possível abrir a demonstração neste navegador." },
    en: { title: "Gyst: demo with fictional data", loading: "Loading the demo", failed: "This browser could not open the demo." },
  }[language];

  document.documentElement.lang = language === "pt" ? "pt-BR" : "en";
  document.documentElement.dataset.theme = theme;
  document.title = text.title;

  let isReady = false;
  const showFailure = () => {
    if (isReady) return;
    document.getElementById("bar").hidden = true;
    document.getElementById("message").textContent = text.failed;
  };

  // The app is laid out for phones. Frames narrower than one get the same layout, scaled down.
  const narrowestPhone = 360;
  let scale = 1;
  const fitToFrame = () => {
    scale = Math.min(1, innerWidth / narrowestPhone);
    const app = document.getElementById("app");
    app.style.width = `${innerWidth / scale}px`;
    app.style.height = `${innerHeight / scale}px`;
    app.style.transform = scale < 1 ? `scale(${scale})` : "";
  };
  addEventListener("resize", fitToFrame);
  // Compose locates touches by clientX/clientY, which ignore the scale, and the mouse by offsetX/offsetY, which do not.
  for (const axis of ["clientX", "clientY"]) {
    const { get } = Object.getOwnPropertyDescriptor(MouseEvent.prototype, axis);
    Object.defineProperty(PointerEvent.prototype, axis, { configurable: true, get() { return get.call(this) / scale; } });
  }
  addEventListener("DOMContentLoaded", () => {
    document.getElementById("message").textContent = text.loading;
    fitToFrame();
  });
  addEventListener("error", showFailure, true);
  addEventListener("unhandledrejection", showFailure);

  // Compose times its animations from the frame clock and does not read prefers-reduced-motion.
  // Running that clock far ahead makes every transition land on its final frame.
  const requestFrame = window.requestAnimationFrame.bind(window);
  let skippedMillis = 0;
  window.requestAnimationFrame = (callback) =>
    requestFrame((time) => {
      if (reducesMotion.matches) skippedMillis += 1000;
      callback(time + skippedMillis);
    });

  // A sandboxed iframe has no usable cache: Chrome throws when `caches` is read, Firefox when it is used.
  // Compose only uses it when it is present.
  if (window.origin === "null") Object.defineProperty(window, "caches", { value: undefined });

  // Compose keeps Tab inside the app, so an embedding page needs Escape to hand keyboard focus back.
  addEventListener("keydown", (event) => {
    if (event.key === "Escape" && window.parent !== window) window.parent.postMessage({ type: "demo-escape" }, "*");
  }, true);

  globalThis.gystDemo = {
    language,
    theme,
    ready() {
      if (isReady) return;
      isReady = true;
      document.getElementById("splash").hidden = true;
      window.parent.postMessage({ type: "demo-ready" }, "*");
    },
  };
})();
