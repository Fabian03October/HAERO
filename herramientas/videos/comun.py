"""
Videos tutoriales de SICOMED: un navegador hace los pasos solo, con voz, subtítulos y el recuadro rojo del manual.

Cada video es un archivo en videos/ que usa Video(...). Correr:  .venv/bin/python -m videos.<nombre>
Sale en salida/<nombre>.mp4. La voz se guarda en cache/ y no se vuelve a pedir si el texto no cambia.
Requiere: SICOMED local corriendo (frontend 4200, backend 8080), ffmpeg y la variable JWT_SECRET del backend.
"""
import base64
import hashlib
import hmac
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from playwright.sync_api import sync_playwright

AQUI = Path(__file__).parent
CACHE = AQUI / "cache"
SALIDA = AQUI / "salida"
URL = os.environ.get("SICOMED_URL", "http://localhost:4200")
VOZ = os.environ.get("SICOMED_VOZ", "es-MX-JorgeNeural")
ANCHO, ALTO = 1366, 768

# Recuadro rojo, subtítulo y cursor: se dibujan encima de la página (no tocan SICOMED).
AYUDAS_JS = """
(() => {
  if (window.__tutorial) return;
  window.__tutorial = true;
  const estilo = document.createElement('style');
  estilo.textContent = `
    #tut-caja { position: fixed; border: 4px solid #e02424; border-radius: 10px; box-shadow: 0 0 0 4px rgba(224,36,36,.18);
                pointer-events: none; z-index: 2147483646; transition: all .35s ease; display: none; }
    #tut-sub { position: fixed; left: 50%; bottom: 26px; transform: translateX(-50%); max-width: 78%; background: rgba(20,20,20,.86);
               color: #fff; font: 600 20px/1.35 system-ui, sans-serif; padding: 12px 20px; border-radius: 12px; text-align: center;
               z-index: 2147483647; pointer-events: none; display: none; }
    #tut-cursor { position: fixed; width: 22px; height: 22px; border-radius: 50%; background: rgba(224,36,36,.85); border: 3px solid #fff;
                  box-shadow: 0 2px 8px rgba(0,0,0,.4); z-index: 2147483647; pointer-events: none; transition: left .5s ease, top .5s ease;
                  left: 50%; top: 50%; }
    #tut-cursor.clic { transform: scale(.7); }`;
  const listo = () => {
    document.head.appendChild(estilo);
    for (const id of ['tut-caja', 'tut-sub', 'tut-cursor']) {
      const d = document.createElement('div'); d.id = id; document.body.appendChild(d);
    }
  };
  if (document.body) listo(); else document.addEventListener('DOMContentLoaded', listo);
  window.__caja = (r) => { const c = document.getElementById('tut-caja'); if (!r) { c.style.display = 'none'; return; }
    Object.assign(c.style, { display: 'block', left: (r.x - 6) + 'px', top: (r.y - 6) + 'px', width: (r.width + 12) + 'px', height: (r.height + 12) + 'px' }); };
  window.__sub = (t) => { const s = document.getElementById('tut-sub'); s.textContent = t || ''; s.style.display = t ? 'block' : 'none'; };
  window.__cursor = (x, y, clic) => { const c = document.getElementById('tut-cursor'); c.style.left = (x - 11) + 'px'; c.style.top = (y - 11) + 'px';
    c.classList.toggle('clic', !!clic); };
})();
"""


def _token(usuario: str, rol: str) -> str:
    """Token de la sesión local (como el que da el login), firmado con el JWT_SECRET del backend local."""
    # Igual que el backend local: JWT_SECRET tal cual, o si no hay, el archivo ~/.hraeo/jwt-secret (en base64).
    secreto = os.environ.get("JWT_SECRET", "").strip()
    clave = secreto.encode() if secreto else base64.b64decode(Path("~/.hraeo/jwt-secret").expanduser().read_text().strip())
    b64 = lambda d: base64.urlsafe_b64encode(d).rstrip(b"=")
    ahora = int(time.time())
    alg, firma = ("HS512", hashlib.sha512) if len(clave) >= 64 else ("HS256", hashlib.sha256)
    cabeza = b64(json.dumps({"alg": alg}).encode())
    cuerpo = b64(json.dumps({"sub": usuario, "rol": rol, "iat": ahora, "exp": ahora + 4 * 3600}).encode())
    return (cabeza + b"." + cuerpo + b"." + b64(hmac.new(clave, cabeza + b"." + cuerpo, firma).digest())).decode()


def _voz(texto: str) -> Path:
    CACHE.mkdir(exist_ok=True)
    archivo = CACHE / (hashlib.sha1(f"{VOZ}|{texto}".encode()).hexdigest()[:16] + ".mp3")
    if not archivo.exists():
        # En otro proceso: Playwright ya tiene su propio ciclo de eventos en este hilo.
        subprocess.run([str(Path(sys.executable).parent / "edge-tts"), "--voice", VOZ, "--rate=-4%", "--text", texto,
                        "--write-media", str(archivo)], check=True, capture_output=True)
    return archivo


def _duracion(archivo: Path) -> float:
    salida = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(archivo)],
                            capture_output=True, text=True, check=True).stdout
    return float(salida.strip())


class Video:
    def __init__(self, nombre: str, usuario: str = "farmacia", rol: str = "FARMACIA", nombre_completo: str = "Prueba Farmacia"):
        self.nombre, self.usuario, self.rol, self.nombre_completo = nombre, usuario, rol, nombre_completo
        self.audios: list[tuple[float, Path]] = []

    def __enter__(self):
        self._dir = Path(tempfile.mkdtemp(prefix="video-"))
        self._pw = sync_playwright().start()
        self._nav = self._pw.chromium.launch()
        self._ctx = self._nav.new_context(viewport={"width": ANCHO, "height": ALTO}, record_video_dir=str(self._dir),
                                          record_video_size={"width": ANCHO, "height": ALTO}, locale="es-MX")
        sesion = {"nombreCompleto": self.nombre_completo, "nombreUsuario": self.usuario, "rol": self.rol,
                  "debeCambiarContrasena": False, "versionPoliticasAceptada": "1.0", "fechaAceptacionPoliticas": "2026-10-21T09:21:00"}
        self._ctx.add_init_script(f"""
            try {{ if (!sessionStorage.getItem('tut-ok')) {{
              localStorage.setItem('hraeo.token', {json.dumps(_token(self.usuario, self.rol))});
              localStorage.setItem('hraeo.session', {json.dumps(json.dumps(sesion))});
              localStorage.setItem('hraeo.actividad', String(Date.now()));
              sessionStorage.setItem('tut-ok', '1'); }} }} catch (e) {{}}
        """ + AYUDAS_JS)
        self.page = self._ctx.new_page()
        self._inicio = time.monotonic()
        return self

    # ---------- lo que se usa en cada video ----------

    def ir(self, ruta: str):
        self.page.goto(URL + ruta)
        self.page.wait_for_load_state("networkidle")

    def decir(self, texto: str, en=None, espera_extra: float = 0.4):
        """Narra el texto (con subtítulo); si se da 'en', lo resalta mientras habla."""
        audio = _voz(texto)
        if en is not None:
            self.resaltar(en)
        self.audios.append((time.monotonic() - self._inicio, audio))
        self.page.evaluate("t => window.__sub && window.__sub(t)", texto)
        self.page.wait_for_timeout(int((_duracion(audio) + espera_extra) * 1000))
        self.page.evaluate("() => window.__sub && window.__sub('')")

    def resaltar(self, objetivo):
        loc = self._loc(objetivo)
        loc.scroll_into_view_if_needed()
        caja = loc.bounding_box()
        self.page.evaluate("r => window.__caja && window.__caja(r)", caja)
        if caja:
            self.page.evaluate("([x, y]) => window.__cursor && window.__cursor(x, y)", [caja["x"] + caja["width"] / 2, caja["y"] + caja["height"] / 2])
        self.page.wait_for_timeout(600)

    def quitar_resaltado(self):
        self.page.evaluate("() => window.__caja && window.__caja(null)")

    def clic(self, objetivo, pausa: int = 700):
        loc = self._loc(objetivo)
        self.resaltar(loc)
        caja = loc.bounding_box()
        if caja:
            self.page.evaluate("([x, y]) => window.__cursor(x, y, true)", [caja["x"] + caja["width"] / 2, caja["y"] + caja["height"] / 2])
        loc.click()
        self.page.wait_for_timeout(250)
        self.page.evaluate("() => { const c = document.getElementById('tut-cursor'); c && c.classList.remove('clic'); }")
        self.quitar_resaltado()
        self.page.wait_for_timeout(pausa)

    def escribir(self, objetivo, texto: str, enter: bool = False, pausa: int = 600):
        loc = self._loc(objetivo)
        self.resaltar(loc)
        loc.click()
        loc.press_sequentially(texto, delay=70)
        if enter:
            loc.press("Enter")
        self.quitar_resaltado()
        self.page.wait_for_timeout(pausa)

    def pausa(self, segundos: float):
        self.page.wait_for_timeout(int(segundos * 1000))

    def _loc(self, objetivo):
        return self.page.locator(objetivo).first if isinstance(objetivo, str) else objetivo

    # ---------- cierre: video + voz en un MP4 ----------

    def __exit__(self, tipo, valor, traza):
        self.pausa(1.2)
        video = self.page.video.path()
        self._ctx.close()
        self._nav.close()
        self._pw.stop()
        if tipo is not None:
            print("El video se detuvo por un error; se guarda lo grabado en", self._dir)
            return False
        SALIDA.mkdir(exist_ok=True)
        destino = SALIDA / f"{self.nombre}.mp4"
        entradas, filtros = ["-i", str(video)], []
        for i, (inicio, audio) in enumerate(self.audios, start=1):
            entradas += ["-i", str(audio)]
            ms = int(inicio * 1000)
            filtros.append(f"[{i}:a]adelay={ms}|{ms}[a{i}]")
        if self.audios:
            mezcla = "".join(f"[a{i}]" for i in range(1, len(self.audios) + 1))
            filtros.append(f"{mezcla}amix=inputs={len(self.audios)}:normalize=0[voz]")
            mapa = ["-filter_complex", ";".join(filtros), "-map", "0:v", "-map", "[voz]"]
        else:
            mapa = ["-map", "0:v"]
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *entradas, *mapa, "-c:v", "libx264", "-preset", "medium", "-crf", "22",
                        "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", str(destino)], check=True)
        shutil.rmtree(self._dir, ignore_errors=True)
        print("Video listo:", destino)
        return False
