// Outil de développement FACULTATIF (non utilisé par la compilation de l'application).
// Compile blur.vert/blur.frag dans un WebGL2 (même langage GLSL ES 3.00 que OpenGL ES 3.0) et vérifie :
// compilation, absence de halo autour d'un sujet net, couleurs préservées, orientation, vue profondeur.
// Usage : npm i playwright && node test.js   (Chromium requis)
// Valide blur.vert / blur.frag dans un WebGL2 (GLSL ES 3.00, comme OpenGL ES 3.0 sur Android).
const { chromium } = require('playwright');
const fs = require('fs');
const root = require('path').join(__dirname, '../../app/src/main/assets/shaders') + '/';
const vert = fs.readFileSync(root + 'blur.vert', 'utf8');
const frag = fs.readFileSync(root + 'blur.frag', 'utf8');

(async () => {
  const browser = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const page = await browser.newPage();
  page.on('console', m => console.log('[page]', m.text()));
  const result = await page.evaluate(async ({ vert, frag }) => {
    const W = 256, H = 64;
    const canvas = document.createElement('canvas'); canvas.width = W; canvas.height = H;
    const gl = canvas.getContext('webgl2', { antialias: false, preserveDrawingBuffer: true });
    if (!gl) return { error: 'WebGL2 indisponible' };
    gl.getExtension('EXT_color_buffer_float');
    function sh(type, src) {
      const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error('shader: ' + gl.getShaderInfoLog(s));
      return s;
    }
    const prog = gl.createProgram();
    gl.attachShader(prog, sh(gl.VERTEX_SHADER, vert)); gl.attachShader(prog, sh(gl.FRAGMENT_SHADER, frag));
    gl.linkProgram(prog);
    if (!gl.getProgramParameter(prog, gl.LINK_STATUS)) throw new Error('link: ' + gl.getProgramInfoLog(prog));
    gl.useProgram(prog);
    const vao = gl.createVertexArray(); gl.bindVertexArray(vao);

    function run(imgFn, depthFn, opts) {
      const img = new Uint8Array(W * H * 4), dep = new Float32Array(W * H);
      for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
        const c = imgFn(x, y); const i = (y * W + x) * 4;
        img[i] = c[0]; img[i + 1] = c[1]; img[i + 2] = c[2]; img[i + 3] = 255;
        dep[y * W + x] = depthFn(x, y);
      }
      const t0 = gl.createTexture(); gl.activeTexture(gl.TEXTURE0); gl.bindTexture(gl.TEXTURE_2D, t0);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, W, H, 0, gl.RGBA, gl.UNSIGNED_BYTE, img);
      gl.generateMipmap(gl.TEXTURE_2D);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR_MIPMAP_LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      const t1 = gl.createTexture(); gl.activeTexture(gl.TEXTURE1); gl.bindTexture(gl.TEXTURE_2D, t1);
      gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);
      gl.texImage2D(gl.TEXTURE_2D, 0, gl.R16F, W, H, 0, gl.RED, gl.FLOAT, dep);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
      gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
      const L = Math.max(W, H), n = opts.f;
      const strength = Math.min(1, 1.4 / n), maxR = 0.03 * L;
      const u = (k) => gl.getUniformLocation(prog, k);
      gl.uniform1i(u('uImage'), 0); gl.uniform1i(u('uDepth'), 1);
      gl.uniform2f(u('uSize'), W, H); gl.uniform2f(u('uDepthSize'), W, H); gl.uniform1f(u('uFocus'), opts.focus);
      gl.uniform1f(u('uScale'), strength * maxR); gl.uniform1f(u('uDead'), 0.03 * Math.sqrt(n / 1.4));
      gl.uniform1f(u('uMaxR'), maxR); gl.uniform1f(u('uHighlight'), opts.hl ?? 2);
      gl.uniform1i(u('uSamples'), 40); gl.uniform1i(u('uShowDepth'), opts.showDepth ? 1 : 0);
      gl.viewport(0, 0, W, H); gl.drawArrays(gl.TRIANGLES, 0, 3);
      const out = new Uint8Array(W * H * 4); gl.readPixels(0, 0, W, H, gl.RGBA, gl.UNSIGNED_BYTE, out);
      return (x, y) => { const i = (y * W + x) * 4; return [out[i], out[i + 1], out[i + 2], out[i + 3]]; };
    }
    const res = {};
    // 1) halo : sujet rouge net à gauche (proche), fond bleu flou à droite (loin)
    let px = run((x) => x < 128 ? [255, 0, 0] : [0, 0, 255], (x) => x < 128 ? 1 : 0, { f: 1.4, focus: 1 });
    let maxRed = 0, subjectOk = true;
    for (let y = 0; y < H; y++) {
      for (let x = 128; x < 140; x++) maxRed = Math.max(maxRed, px(x, y)[0]);
      if (px(60, y)[0] !== 255 || px(60, y)[2] !== 0) subjectOk = false;
    }
    res.haloProfile = []; for (let x = 124; x < 142; x++) res.haloProfile.push(x + ':' + px(x, 30)[0]); res.haloMaxRedInBackground = maxRed; res.subjectUntouched = subjectOk; res.bgFar = px(220, 30);
    // 2) image uniforme + dégradé de profondeur : la couleur doit être préservée
    px = run(() => [102, 128, 153], (x) => x / W, { f: 1.4, focus: 1 });
    let dev = 0; for (let x = 0; x < W; x += 7) { const c = px(x, 20); dev = Math.max(dev, Math.abs(c[0] - 102), Math.abs(c[1] - 128), Math.abs(c[2] - 153)); }
    res.uniformMaxDeviation = dev;
    // 3) rayures en arrière-plan flou : le contraste doit baisser fortement
    px = run((x) => ((Math.floor(x / 3) % 2) ? [0, 0, 0] : [255, 255, 255]), () => 0, { f: 1.4, focus: 1, hl: 0 });
    let c = 0; for (let x = 100; x < 150; x++) c += Math.abs(px(x, 30)[0] - px(x + 1, 30)[0]);
    res.stripesContrastBlurred = c / 50;
    px = run((x) => ((Math.floor(x / 3) % 2) ? [0, 0, 0] : [255, 255, 255]), () => 0, { f: 16, focus: 1, hl: 0 });
    c = 0; for (let x = 100; x < 150; x++) c += Math.abs(px(x, 30)[0] - px(x + 1, 30)[0]);
    res.stripesContrastF16 = c / 50;
    // 4) orientation : dégradé vertical dans l'image, plan net → sortie identique (pas de retournement)
    px = run((x, y) => [y * 4, 0, 0], () => 0.5, { f: 2.8, focus: 0.5 });
    res.orientationTopRow = px(10, 0)[0]; res.orientationBottomRow = px(10, 63)[0];
    // 5) visualisation de la profondeur
    px = run(() => [0, 0, 0], (x) => x / W, { f: 2.8, focus: 0.9, showDepth: true });
    res.depthViewMid = px(128, 10)[0];
    res.glError = gl.getError();
    return res;
  }, { vert, frag }).catch(e => ({ error: String(e) }));
  console.log(JSON.stringify(result, null, 2));
  await browser.close();
})();
