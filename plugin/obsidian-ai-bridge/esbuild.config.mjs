import esbuild from "esbuild";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire, isBuiltin } from "node:module";

const require = createRequire(import.meta.url);
const root = path.dirname(fileURLToPath(import.meta.url));
const outdir = path.join(root, "dist");

const copyDir = (from, to) => {
  if (!fs.existsSync(from)) return;
  fs.mkdirSync(path.dirname(to), { recursive: true });
  fs.cpSync(from, to, { recursive: true });
};


fs.mkdirSync(outdir, { recursive: true });

const workerPlugin = {
  name: "pdf-worker-as-text",
  setup(build) {
    build.onResolve({ filter: /pdf\.worker\.min\.mjs\?raw$/ }, (args) => ({
      path: "pdfjs-dist/legacy/build/pdf.worker.min.mjs",
      namespace: "pdf-worker-text",
    }));
    build.onLoad({ filter: /.*/, namespace: "pdf-worker-text" }, (args) => ({
      contents: `export default ${JSON.stringify(fs.readFileSync(require.resolve(args.path), "utf8"))};`,
      loader: "js",
    }));
  },
};

// Do not enumerate the ancestors of Desktop. Resolve the specific imports
// from each source file and let Node read the requested file directly.
const localFiles = {
  name: "node-local-files",
  setup(build) {
    build.onResolve({filter: /.*/}, ({path: id, importer}) => {
      if (id === "obsidian" || id === "electron" || isBuiltin(id)) return {path:id, external:true};
      const from = importer ? path.resolve(root, importer) : fileURLToPath(import.meta.url);
      let resolved;
      if (id.startsWith(".") || path.isAbsolute(id)) {
        const base = path.resolve(path.dirname(from), id);
        resolved = ["", ".ts",".js",".cjs",".mjs",".json","/index.js","/index.ts"]
          .map(ext => path.normalize(base+ext)).find(f => fs.statSync(f,{throwIfNoEntry:false})?.isFile());
      }
      resolved ??= createRequire(from).resolve(id);
      return {path:path.relative(root,resolved).replaceAll("\\", "/"),namespace:"source"};
    });
    build.onLoad({filter:/.*/,namespace:"source"}, ({path:file}) => ({
      contents:file.endsWith("pdfjs-dist/legacy/build/pdf.mjs")
        ? fs.readFileSync(path.resolve(root,file),"utf8").replaceAll("import.meta.url",
           'require("node:url").pathToFileURL(require("node:path").resolve("main.js")).href')
        : fs.readFileSync(path.resolve(root,file)),
      loader: file.endsWith(".ts") ? "ts" : file.endsWith(".json") ? "json" : "js"
    }));
  },
};
const result = await esbuild.build({
  entryPoints: [path.join(root,"src/main.ts")],
  bundle: true,
  outfile: path.join(outdir,"main.js"),
  format: "cjs",
  platform: "node",
  target: "es2022",
  write: false,
  plugins: [workerPlugin,localFiles],
  define: { "process.env.NODE_ENV": JSON.stringify("production") },
});
fs.writeFileSync(path.join(outdir, "main.js"), result.outputFiles[0].contents);

fs.copyFileSync(path.join(root, "manifest.json"), path.join(outdir, "manifest.json"));
if (fs.existsSync(path.join(root, "styles.css"))) {
  fs.copyFileSync(path.join(root, "styles.css"), path.join(outdir, "styles.css"));
}
if (fs.existsSync(path.join(root, "render_page.py"))) {
  fs.copyFileSync(path.join(root, "render_page.py"), path.join(outdir, "render_page.py"));
}

const pdfRoot = path.dirname(require.resolve("pdfjs-dist/package.json"));
copyDir(path.join(pdfRoot, "cmaps"), path.join(outdir, "assets/cmaps"));
copyDir(path.join(pdfRoot, "standard_fonts"), path.join(outdir, "assets/standard_fonts"));
copyDir(path.join(pdfRoot, "wasm"), path.join(outdir, "assets/wasm"));

const mainSize = fs.statSync(path.join(outdir, "main.js")).size;
console.log(`built dist/main.js (${(mainSize / 1024 / 1024).toFixed(2)} MiB)`);
