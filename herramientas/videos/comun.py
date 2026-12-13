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
# La página se dibuja a 1536x864 con zoom 1.25: el video sale en 1920x1080 (Full HD) con letra legible.
ANCHO, ALTO, ZOOM = 1536, 864, 1.25
GUINDA, DORADO = "#5f1630", "#b08d3c"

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
  // Si la página se reemplazó (p. ej. la tarjeta de la intro), vuelve a poner las ayudas.
  const el = (id) => { if (!document.getElementById(id)) listo(); return document.getElementById(id); };
  window.__caja = (r) => { const c = el('tut-caja'); if (!r) { c.style.display = 'none'; return; }
    Object.assign(c.style, { display: 'block', left: (r.x - 6) + 'px', top: (r.y - 6) + 'px', width: (r.width + 12) + 'px', height: (r.height + 12) + 'px' }); };
  window.__sub = (t) => { const s = el('tut-sub'); s.textContent = t || ''; s.style.display = t ? 'block' : 'none'; };
  window.__cursor = (x, y, clic) => { const c = el('tut-cursor'); c.style.left = (x - 11) + 'px'; c.style.top = (y - 11) + 'px';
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


# ---------- Privacidad: la base local trae pacientes y médicos REALES (espejo de Intelisis) ----------
# Dentro del navegador del video, al leer las respuestas de la API, sus nombres se cambian por nombres ficticios
# (siempre el mismo ficticio para el mismo real). La base no se toca. Los pacientes y usuarios de prueba se quedan igual.
PRIVACIDAD_JS = r"""
(() => {
  const N = ['ANA','LUIS','ROSA','JORGE','ELENA','PEDRO','SOFIA','MARIO','LAURA','RAUL','TERESA','HUGO','IRMA','OSCAR','NORMA',
             'IVAN','PAULA','SERGIO','BEATRIZ','RAMON'];
  const A = ['ALVAREZ','BRAVO','CAMPOS','DELGADO','ESTRADA','FUENTES','GALVAN','IBARRA','JUAREZ','LEYVA','MEDINA','NAVARRO',
             'OROZCO','PADILLA','QUIROZ','ROSALES','SALAZAR','TAPIA','URIBE','VILLA'];
  const PERSONA = new Set(['paciente','pacienteNombre','nombrePaciente','medico','nombreMedico','medicoNombre','anestesiologo']);
  const PRUEBA = /^(.* \d+|MARIA LOPEZ RUIZ|PRUEBA.*|Prueba .*)$/;
  const ficticio = (real) => {
    const t = real.trim();
    if (!t || PRUEBA.test(t)) return real;
    let h = 2166136261;
    for (const c of t.toUpperCase()) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619) >>> 0; }
    const n = `${N[h % 20]} ${A[(h >>> 5) % 20]} ${A[(h >>> 10) % 20]}`;
    return t === t.toUpperCase() ? n : n.toLowerCase().replace(/(^|\s)\S/g, (x) => x.toUpperCase());
  };
  const limpiar = (o) => {
    // Listas de solo nombres de las direcciones de médicos o pacientes (p. ej. el filtro de médicos de Quimio).
    if (Array.isArray(o) && /medicos|anestesiologos|pacientes/.test(urlActual) && o.every((x) => typeof x === 'string' && /^[A-ZÁÉÍÓÚÑÜ.]+(\s+[A-ZÁÉÍÓÚÑÜ.]+){1,5}\s*$/.test(x)))
      return o.map(ficticio);
    if (Array.isArray(o)) { o.forEach((x, i) => { o[i] = limpiar(x); }); return o; }
    if (!o || typeof o !== 'object') return o;
    const persona = 'expediente' in o || 'idPaciente' in o;
    for (const k of Object.keys(o)) {
      const v = o[k];
      if (typeof v === 'string' && (PERSONA.has(k) || (k === 'nombre' && persona))) o[k] = ficticio(v);
      else o[k] = limpiar(v);
    }
    return o;
  };
  // Angular lee cada respuesta con XHR y en seguida hace JSON.parse: así sabemos de qué dirección viene.
  let urlActual = '';
  const abrir = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (metodo, url, ...resto) { this.__url = String(url); return abrir.call(this, metodo, url, ...resto); };
  const respuesta = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype, 'response');
  Object.defineProperty(XMLHttpRequest.prototype, 'response', { configurable: true,
    get() { urlActual = this.__url || ''; return respuesta.get.call(this); } });
  window.__ficticio = ficticio;
  const parse = JSON.parse;
  JSON.parse = function (texto, reviver) { return limpiar(parse.call(this, texto, reviver)); };
})();
"""


class Video:
    def __init__(self, nombre: str, titulo: str, modulo: str = "Farmacia", usuario: str = "farmacia", rol: str = "FARMACIA",
                 nombre_completo: str = "Prueba Farmacia"):
        """titulo y modulo salen en la intro, p. ej. titulo="Entrega con receta", modulo="Farmacia · Ventanilla"."""
        self.nombre, self.titulo, self.modulo = nombre, titulo, modulo
        self.usuario, self.rol, self.nombre_completo = usuario, rol, nombre_completo
        self.audios: list[tuple[float, Path]] = []
        self._cuadros: list[tuple[float, Path]] = []

    def __enter__(self):
        self._dir = Path(tempfile.mkdtemp(prefix="video-"))
        self._pw = sync_playwright().start()
        self._nav = self._pw.chromium.launch()
        self._ctx = self._nav.new_context(viewport={"width": ANCHO, "height": ALTO}, device_scale_factor=ZOOM, locale="es-MX")
        sesion = {"nombreCompleto": self.nombre_completo, "nombreUsuario": self.usuario, "rol": self.rol,
                  "debeCambiarContrasena": False, "versionPoliticasAceptada": "1.0", "fechaAceptacionPoliticas": "2026-10-21T09:21:00"}
        self._ctx.add_init_script(f"""
            try {{ if (!sessionStorage.getItem('tut-ok')) {{
              localStorage.setItem('hraeo.token', {json.dumps(_token(self.usuario, self.rol))});
              localStorage.setItem('hraeo.session', {json.dumps(json.dumps(sesion))});
              localStorage.setItem('hraeo.actividad', String(Date.now()));
              sessionStorage.setItem('tut-ok', '1'); }} }} catch (e) {{}}
        """ + PRIVACIDAD_JS + AYUDAS_JS)
        self.page = self._ctx.new_page()
        # Grabación: cuadros JPEG de alta calidad de Chrome (la grabadora de Playwright comprime demasiado).
        self._cdp = self._ctx.new_cdp_session(self.page)
        self._cdp.on("Page.screencastFrame", self._cuadro)
        self._inicio = time.time()
        self._cdp.send("Page.startScreencast", {"format": "jpeg", "quality": 92, "maxWidth": 1920, "maxHeight": 1080})
        self._intro()
        return self

    def _cuadro(self, evento):
        archivo = self._dir / f"{len(self._cuadros):06d}.jpg"
        archivo.write_bytes(base64.b64decode(evento["data"]))
        self._cuadros.append((evento["metadata"]["timestamp"], archivo))
        self._cdp.send("Page.screencastFrameAck", {"sessionId": evento["sessionId"]})

    def _tarjeta(self, arriba: str, grande: str, abajo: str, chip: str):
        """Pantalla de título (intro y cierre), con los colores de SICOMED y el logo del HRAEO."""
        self.page.set_content(f"""
          <html><body style="margin:0;height:100vh;display:grid;place-items:center;font-family:system-ui,sans-serif;color:#fff;
            background:radial-gradient(circle at 30% 20%, #7d2342 0%, {GUINDA} 55%, #3d0c1f 100%);overflow:hidden">
          <style>
            @keyframes sube {{ from {{ opacity:0; transform:translateY(24px) }} to {{ opacity:1; transform:none }} }}
            @keyframes linea {{ from {{ width:0 }} to {{ width:340px }} }}
            .a {{ opacity:0; animation: sube .8s ease forwards }}
          </style>
          <div style="text-align:center">
            <img src="{URL}/logo-hraeo-blanco.png" class="a" style="height:78px;animation-delay:.1s">
            <div class="a" style="font-size:20px;letter-spacing:.35em;color:#e9d49a;margin-top:26px;animation-delay:.35s">{arriba}</div>
            <div class="a" style="font-size:92px;font-weight:800;letter-spacing:.04em;margin:6px 0;animation-delay:.55s">{grande}</div>
            <div style="height:4px;background:{DORADO};margin:8px auto 18px;width:0;animation:linea .9s .8s ease forwards"></div>
            <div class="a" style="font-size:34px;font-weight:600;animation-delay:1s">{abajo}</div>
            <div class="a" style="display:inline-block;margin-top:22px;padding:8px 18px;border:2px solid {DORADO};border-radius:999px;
                 font-size:18px;color:#f3e3b5;animation-delay:1.25s">{chip}</div>
          </div></body></html>""")
        self.page.wait_for_timeout(300)

    def _intro(self):
        self._tarjeta("SISTEMA DE CONTROL DE MEDICAMENTOS", "SICOMED", self.titulo, f"Capacitación · {self.modulo}")
        self.decir(f"SICOMED. Capacitación para el personal de {self.modulo.split(' · ')[0]}. {self.titulo}.", espera_extra=1.0, subtitulo=False)

    def capitulo(self, arriba: str, texto: str, narracion: str = ""):
        """Tarjeta de capítulo (p. ej. cada pregunta frecuente). Después hay que volver con v.ir(...)."""
        self._tarjeta(arriba.upper(), "SICOMED", texto, self.titulo)
        self.decir(narracion or texto, espera_extra=0.8, subtitulo=False)

    def _cierre(self):
        self._tarjeta("HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA", "SICOMED", "¡Gracias por ver este video!", "Servicio de Farmacia Hospitalaria")
        self.pausa(3.5)

    # ---------- lo que se usa en cada video ----------

    def ir(self, ruta: str):
        self.page.goto(URL + ruta)
        self.page.wait_for_load_state("networkidle")

    def decir(self, texto: str, en=None, espera_extra: float = 0.4, subtitulo: bool = True):
        """Narra el texto (con subtítulo); si se da 'en', lo resalta mientras habla."""
        audio = _voz(texto)
        if en is not None:
            self.resaltar(en)
        self.audios.append((time.time() - self._inicio, audio))
        if subtitulo:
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
        if tipo is None:
            self._cierre()
        fin = time.time()
        self._cdp.send("Page.stopScreencast")
        self._ctx.close()
        self._nav.close()
        self._pw.stop()
        if tipo is not None:
            print("El video se detuvo por un error; los cuadros quedaron en", self._dir)
            return False
        # Cada cuadro dura hasta que llega el siguiente (Chrome solo manda cuadro cuando algo cambia).
        lista = self._dir / "cuadros.txt"
        with lista.open("w") as f:
            for i, (ts, archivo) in enumerate(self._cuadros):
                hasta = self._cuadros[i + 1][0] if i + 1 < len(self._cuadros) else fin
                f.write(f"file '{archivo}'\nduration {max(hasta - ts, 0.001):.3f}\n")
            f.write(f"file '{self._cuadros[-1][1]}'\n")
        # El primer cuadro marca el cero del video: la voz se recorre igual.
        cero = self._cuadros[0][0] - self._inicio
        SALIDA.mkdir(exist_ok=True)
        destino = SALIDA / f"{self.nombre}.mp4"
        entradas, filtros = ["-f", "concat", "-safe", "0", "-i", str(lista)], []
        for i, (inicio, audio) in enumerate(self.audios, start=1):
            entradas += ["-i", str(audio)]
            ms = max(int((inicio - cero) * 1000), 0)
            filtros.append(f"[{i}:a]adelay={ms}|{ms}[a{i}]")
        mezcla = "".join(f"[a{i}]" for i in range(1, len(self.audios) + 1))
        filtros.append(f"{mezcla}amix=inputs={len(self.audios)}:normalize=0[voz]")
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *entradas, "-filter_complex", ";".join(filtros), "-map", "0:v", "-map", "[voz]",
                        "-vf", "scale=1920:1080:flags=lanczos,format=yuv420p", "-r", "30", "-c:v", "libx264", "-preset", "slow", "-crf", "18",
                        "-tune", "stillimage", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart", str(destino)], check=True)
        shutil.rmtree(self._dir, ignore_errors=True)
        print("Video listo:", destino)
        return False
