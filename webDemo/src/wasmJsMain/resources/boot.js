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
  addEventListener("DOMContentLoaded", () => {
    document.getElementById("message").textContent = text.loading;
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

  // In a sandboxed iframe, merely reading `caches` throws. Compose only uses it when it is present.
  try {
    void window.caches;
  } catch {
    Object.defineProperty(window, "caches", { value: undefined });
  }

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
