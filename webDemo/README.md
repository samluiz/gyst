# Browser demo

The real Gyst interface, compiled to WebAssembly, with fictional data kept in memory. GitHub Pages serves the
generated files in `docs/demo/` at `gyst.samluiz.com/demo/`. Nothing is saved: reloading starts over.

`:webDemo` compiles the sources in `shared/src/commonMain` directly and replaces only what needs SQLite, accounts or
device features. It is configured only with `-Pgyst.webDemo=true`, so the other builds never see it.

## Regenerate `docs/demo`

The Kotlin link and the optimizer each need several GB, so run them as two builds:

```bash
./gradlew --no-daemon -Pgyst.webDemo=true -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs=-Xmx3600m :webDemo:compileProductionExecutableKotlinWasmJs \
  -x :webDemo:compileProductionExecutableKotlinWasmJsOptimize
BINARYEN_CORES=3 ./gradlew --no-daemon -Pgyst.webDemo=true -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs=-Xmx900m :webDemo:publishDemo
```

Tests: `./gradlew -Pgyst.webDemo=true :webDemo:wasmJsBrowserTest` (needs Chrome; set `CHROME_BIN` if it is not found).

View locally: `python3 -m http.server 8000 --directory docs`, then open <http://localhost:8000/demo/>.

## Embedding

- Query: `?lang=pt|en` and `?theme=light|dark`. Without them the demo follows the browser.
- Works in `<iframe sandbox="allow-scripts">`. The host must send `Access-Control-Allow-Origin: *`, as GitHub Pages does.
- Sends `{type: "demo-ready"}` to the parent window once the first screen is drawn.
- Sends `{type: "demo-escape"}` when Escape is pressed. Tab never leaves the app, so use it to move focus out of the frame.
