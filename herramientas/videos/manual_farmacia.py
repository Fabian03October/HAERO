"""Genera docs/manuales/Manual SICOMED Farmacia.pdf: el manual completo de Farmacia, con capturas del local.

Los nombres de pacientes y médicos de las capturas salen ficticios (PRIVACIDAD_JS, igual que en los videos).
Uso (con el local corriendo, igual que los videos):  PYTHONPATH=. .venv/bin/python manual_farmacia.py
"""
import base64
import json
from pathlib import Path

from playwright.sync_api import sync_playwright

from comun import AYUDAS_JS, PRIVACIDAD_JS, URL, _token

AQUI = Path(__file__).resolve().parent
DESTINO = AQUI.parent.parent / "docs" / "manuales" / "Manual SICOMED Farmacia.pdf"
SESION = {"nombreCompleto": "Prueba Farmacia", "nombreUsuario": "farmacia", "rol": "FARMACIA", "debeCambiarContrasena": False,
          "versionPoliticasAceptada": "1.0", "fechaAceptacionPoliticas": "2026-10-21T09:21:00"}
DIA_CON_SURTIDOS = "2026-12-12"
HISTORIAL = "button[title^='Historial: agrega a esta tarjeta']"


# Cada sección: (parte, título, menú, para qué sirve, captura, pasos, ojo, video)
# captura = (ruta, acciones(pg) o None, selector del recuadro rojo o None)
def _carrito(pg):
    pg.click("button:has-text('🛒 Surtir')"); pg.wait_for_timeout(1200)
    pg.click("main button:has-text('Surtir a todos')"); pg.wait_for_timeout(2500)


def _surtidos(pg):
    pg.click("button:has-text('Surtidos del día')"); pg.wait_for_timeout(1200)
    pg.fill("input[aria-label='Día']", DIA_CON_SURTIDOS); pg.wait_for_timeout(2000)


def _egresado(pg):
    pg.click("main button:has-text('Hclin-AIS5')"); pg.wait_for_timeout(1500)
    pg.locator("button.anterior").first.click(); pg.wait_for_timeout(2500)


def _escanear_caja(pg):
    pg.fill("#codigo-caja", "CAJA-006"); pg.press("#codigo-caja", "Enter"); pg.wait_for_timeout(2500)


def _quimio(pg):
    pg.fill("[placeholder='Folio de la hoja, expediente o nombre del paciente']", "118834")
    pg.press("[placeholder='Folio de la hoja, expediente o nombre del paciente']", "Enter"); pg.wait_for_timeout(1500)
    pg.locator("main button:text-is('Surtir')").first.click(); pg.wait_for_timeout(2500)


def _buscar_hojas(pg):
    pg.fill("input[name=desde]", DIA_CON_SURTIDOS); pg.fill("input[name=hasta]", DIA_CON_SURTIDOS)
    pg.click("main button:text-is('Buscar')"); pg.wait_for_timeout(2000)


def _traza(pg):
    pg.fill("[placeholder^='Medicamento, clave, lote']", "2601025"); pg.click("main button:text-is('Buscar')"); pg.wait_for_timeout(2500)


SECCIONES = [
    # ---------------- PARTE 1 ----------------
    ("Empezar", "Entrar al sistema", "Dirección: https://172.16.5.190:8090",
     "Abrir SICOMED con tu usuario y tu contraseña.",
     ("/login", None, None),
     ["Abre Google Chrome o Microsoft Edge.", "Escribe la dirección de arriba y presiona Enter.",
      "Escribe tu <b>usuario</b> y tu <b>contraseña</b>. El ojito 👁 te deja ver la contraseña para revisarla.",
      "Da clic en <b>Iniciar sesión</b> (o presiona Enter)."],
     ["¿Dice \"Usuario o contraseña incorrectos\"? Revisa que no esté prendida la tecla <b>Bloq Mayús</b>.",
      "Si te equivocas 5 veces, la cuenta se bloquea <b>10 minutos</b>. Espera y vuelve a intentar.",
      "¿Olvidaste tu contraseña? Escribe al correo del administrador que aparece en la pantalla.",
      "Todo lo que hagas queda con tu usuario. <b>Nunca</b> prestes tu contraseña ni uses la de otro."], None),
    ("Empezar", "Cambiar tu contraseña", "Arriba a la derecha: Mi contraseña",
     "Poner una contraseña nueva. La primera vez el sistema te manda aquí solo.",
     ("/cambiar-contrasena", None, None),
     ["Escribe tu contraseña <b>actual</b> (la temporal, si es la primera vez).",
      "Escribe la <b>nueva</b>: de 8 a 10 letras y números, con al menos una letra y un número.",
      "Escríbela otra vez en <b>Confirmar</b>, igualita.", "Da clic en <b>Guardar contraseña</b>."],
     ["Ejemplo de contraseña válida: Farma2026 (no copies esa, inventa la tuya)."], None),
    ("Empezar", "Aceptar las políticas de uso", "Arriba a la derecha: Políticas",
     "Leer cómo se usa el sistema y cómo se cuidan los datos de los pacientes.",
     ("/politicas", None, None),
     ["Lee las políticas completas (baja con la rueda del ratón).",
      "Marca la casilla \"Yo, (tu nombre)… he leído y acepto…\".", "Da clic en <b>Acepto y deseo continuar</b>."],
     ["Si eliges <b>No acepto</b>, no podrás usar el sistema.",
      "Si sale una versión nueva de las políticas, te las vuelve a pedir."], None),
    ("Empezar", "La pantalla de Inicio", "Menú: Inicio",
     "Ver de un vistazo cómo va el día en Farmacia.",
     ("/farmacia", None, None),
     ["Arriba a la derecha: tu nombre (revisa que sea <b>tu</b> sesión), Políticas, Mi contraseña y Cerrar sesión.",
      "Los <b>contadores</b>: pacientes atendidos hoy, despachos por recibir, piezas en Farmacia y lotes por caducar.",
      "El aviso amarillo te dice si falta dar de baja algún día en Intelisis.",
      "Abajo: lo que está bajo el mínimo y lo que debe salir primero."],
     ["Las ☰ tres rayitas de arriba esconden o muestran el menú."], None),
    ("Empezar", "El menú de Farmacia", "Lado izquierdo de la pantalla",
     "Llegar a cualquier pantalla. Está en cuatro grupos.",
     ("/farmacia", lambda pg: pg.click("nav >> text=Ventanilla"), "nav"),
     ["<b>Ventanilla</b> (pacientes con receta): Entrega con receta · Recetas parciales · Devoluciones.",
      "<b>Atención en piso</b>: Hospitalización · Quimioterapia · Quirófano: cajas · Quirófano: catálogo.",
      "<b>Abasto e inventario</b>: Solicitudes a Almacén · Recepción de despachos · Devolución de stock · Entrada directa · Existencias · Caducados y mermas.",
      "<b>Consultas y cierre</b>: Hojas de baja · Baja en Intelisis · Trazabilidad."],
     ["Da clic en el nombre del grupo para abrirlo. La pantalla donde estás se pinta de <b>dorado</b>.",
      "Si algo no se ve actualizado, presiona <b>F5</b>. Después de una actualización del sistema: <b>Ctrl + F5</b>."], None),
    ("Empezar", "Salir y cuidar tu sesión", "Arriba a la derecha: Cerrar sesión",
     "Que nadie use el sistema con tu nombre.",
     None,
     ["Da clic en <b>Cerrar sesión</b> siempre que dejes la computadora."],
     ["Si no usas el sistema 25 minutos, se cierra solo. Dos minutos antes sale \"¿Sigues ahí?\": da clic en <b>Seguir trabajando</b>.",
      "Solo puedes tener <b>una</b> sesión: si entras en otra computadora, la primera se cierra. "
      "Si se te cerró sin razón, cambia tu contraseña y avisa al administrador."], None),

    # ---------------- PARTE 2 ----------------
    ("Ventanilla", "Entrega con receta", "Ventanilla › Entrega con receta",
     "Registrar lo que le das a un paciente con su receta. Son 3 pasos.",
     ("/farmacia/dispensacion/nueva", None, "text=Buscar al paciente por"),
     ["<b>Busca al paciente</b> por expediente, nombre, CURP o folio de receta y da clic en Buscar. "
      "Si Intelisis no responde, usa <b>Capturar al paciente sin Intelisis</b>.",
      "Revisa el <b>folio</b> de la receta y agrega las <b>claves</b> con sus piezas indicadas.",
      "<b>Escanea</b> cada caja que entregas.",
      "Revisa el <b>Resumen</b> (cuánto pide, cuánto diste, cuánto falta) y da clic en <b>Confirmar entrega</b>.",
      "Imprime la <b>hoja de baja</b> para que el paciente la firme."],
     ["<b>FEFO</b>: sale primero el lote que caduca antes. Si escaneas otro lote, el sistema no lo deja salir.",
      "Si al paciente ya se le dio esa clave en otra receta, escribe una justificación y da <b>Permitir surtir</b>.",
      "<b>Entregar sin escanear</b> es solo para cajas sin código de barras.",
      "¿Lo entregaste otro día? Cambia la <b>Fecha del surtido</b> antes de confirmar.",
      "¿El médico indicó surtir por bloques (ej. cada 2 meses)? Da <b>📅 Por periodos</b> y elige <b>TX 2 meses</b>, <b>TX 1 mes</b>, "
      "<b>TX 3 meses</b> u <b>Otro</b>. No cuenta como faltante."], "01"),
    ("Ventanilla", "Recetas parciales", "Ventanilla › Recetas parciales",
     "Ver las recetas que se surtieron incompletas o que no se pudieron surtir.",
     ("/farmacia/dispensacion/recetas", lambda pg: (pg.locator("tbody tr").first.click(), pg.wait_for_timeout(1500)), "text=Completar entrega"),
     ["Usa los filtros: Todas, Parciales o No dispensadas. O busca por folio, expediente, paciente o clave.",
      "Da clic en una receta: a la derecha ves lo entregado y lo que <b>falta</b>.",
      "Cuando ya haya medicamento, da clic en <b>Completar entrega</b>: te lleva a Entrega con receta con el mismo folio."],
     ["<b>Claves más pendientes</b> te dice qué medicamentos faltan más: sirve para pedir a Almacén."], "02"),
    ("Ventanilla", "Devoluciones de pacientes", "Ventanilla › Devoluciones",
     "Registrar el medicamento que un paciente de Ventanilla regresa.",
     ("/farmacia/dispensacion/devoluciones", None, "text=Busca la entrega"),
     ["<b>Busca la entrega</b>: folio de entrega o receta, expediente, nombre o CURP.",
      "<b>Escanea</b> cada caja que regresa (SICOMED revisa que el lote sea de esa entrega).",
      "Escribe cuántas piezas regresan. Si vienen dañadas, marca <b>Dañado</b>.",
      "Elige qué pasa con la receta: <b>se puede volver a surtir</b> (error al despachar) o <b>se cierra</b>.",
      "El motivo es opcional. Da clic en <b>Registrar devolución</b>."],
     ["Lo que regresa vuelve al <b>mismo lote</b>. Lo dañado <b>no</b> vuelve: queda como merma."], "03"),

    # ---------------- PARTE 3 ----------------
    ("Atención en piso", "Hospitalización: el mapa de camas", "Atención en piso › Hospitalización",
     "Ver quién está en cada cama y lo que cambió en Intelisis.",
     ("/farmacia/hospitalizacion", None, "text=Cancelado por sacar"),
     ["Elige el <b>área</b> (piso o servicio). El número dorado son los avisos nuevos.",
      "Los <b>colores</b>: Pendiente, Surtido, Aviso nuevo, Cancelado por sacar y Vacía.",
      "Da clic en una <b>cama</b> para ver indicaciones, cambios, y quién estuvo antes en esa cama.",
      "Con <b>Buscar paciente en todas las áreas</b> lo encuentras aunque no sepas su cama."],
     ["Arriba dice hace cuánto se leyó Intelisis. Se revisa solo cada 5 minutos."], "04"),
    ("Atención en piso", "Hospitalización: el carrito", "Botón: 🛒 Surtir",
     "Surtir a los pacientes internados y sacar sus hojas de baja.",
     ("/farmacia/hospitalizacion", _carrito, "label.fecha-carrito"),
     ["Da clic en <b>🛒 Surtir</b>. Paso 1: marca a qué pacientes surtes (sin marcar = todos). Ahí también imprimes sus indicaciones.",
      "Da clic en <b>Surtir</b> (o <b>Surtir a todos</b>) para entrar al carrito.",
      "<b>Escanea</b> cada caja. Si no trae código, usa <b>S.S.E.</b> (surtir sin escanear): toma el lote que caduca primero.",
      "Revisa el carrito y da clic en <b>Finalizar</b>; revisa el resumen y da <b>Surtir e imprimir</b>."],
     ["Al meterlo al carrito <b>ya se descuenta</b> del inventario de Farmacia.",
      "En el botón <b>⋯</b> de cada renglón: Sacar, Surtir más, Surtir aditivo, Cambiar clave y Cambiar fecha.",
      "El reloj <b>🕘 Historial</b> de cada tarjeta agrega lo de días anteriores.",
      "Si el carrito del día ya se terminó, lo que surtas después sale como <b>Carrito de urgencia</b> (misma baja del día)."], "04"),
    ("Atención en piso", "Quimioterapia", "Atención en piso › Quimioterapia",
     "Surtir las solicitudes de Oncología Médica, que llegan solas desde Intelisis.",
     ("/farmacia/quimioterapia", _quimio, "text=Medicamentos de la nota"),
     ["Da clic en <b>Surtir</b> en la solicitud (o escribe el folio de la hoja impresa).",
      "SICOMED sugiere la clave de cada medicamento de la nota: <b>elige</b> la clave. Calcula cuántos frascos se necesitan.",
      "Si de algo no hay, márcalo <b>No se surte (sin existencia)</b>.",
      "<b>Escanea</b> las cajas en cualquier orden.",
      "Si sobra parte del último frasco, elige: <b>se desecha</b> (merma) o <b>se guarda</b> (estabilidad).",
      "Si falta un poco para la dosis porque sale de un frasco ya guardado (ej. 400 mg nuevos + 20 mg guardados = 420 mg), "
      "marca <b>El resto sale de un remanente guardado</b>. También si dos pacientes comparten un frasco (video 20).",
      "Da clic en <b>Registrar entrega</b>, revisa y da <b>Sí, registrar</b>."],
     ["<b>Reprogramar</b> cambia la fecha si el paciente viene otro día. <b>Su hoja</b> imprime la solicitud; <b>🖨 Imprimir todas</b>, todas las de la lista.",
      "Tu hoja de baja sale abajo, en Quimioterapias surtidas."], "05"),
    ("Atención en piso", "Quirófano: cajas", "Atención en piso › Quirófano: cajas",
     "Armar, entregar y recibir las cajas de anestesia.",
     ("/farmacia/quirofano/cajas", _escanear_caja, "text=Contenido de la caja"),
     ["<b>Escanea</b> el código de la caja. SICOMED te dice qué le falta y qué tomar del estante.",
      "Mete lo que falta y da clic en <b>Ya lo metí: reponer caja</b>.",
      "Elige turno, sala y anestesiólogo. Revisa con el médico el contenido y da <b>Entregar caja</b>.",
      "Cuando regresa, da <b>Recibir</b> y escribe cuántas piezas regresaron. Lo que se usó se da de baja al paciente.",
      "Al final del turno, <b>Terminar el día</b>."],
     ["Los medicamentos de <b>red fría</b> no se meten a la caja: se entregan aparte.",
      "Si no hay existencia, la caja puede salir incompleta, con su motivo."], "06"),
    ("Atención en piso", "Quirófano: catálogo", "Atención en piso › Quirófano: catálogo",
     "Ver el listado fijo de cada caja. Normalmente solo se consulta.",
     ("/farmacia/quirofano/catalogo", None, None),
     ["Cada caja se da de alta <b>una sola vez</b>, con su nombre, servicio y código de barras.",
      "Desde aquí descargas su <b>vale</b> en PDF o Excel."],
     ["Cambiar el listado pide una justificación."], "06"),

    # ---------------- PARTE 4 ----------------
    ("Abasto e inventario", "Solicitudes a Almacén", "Abasto e inventario › Solicitudes a Almacén",
     "Pedir medicamento a Almacén.",
     ("/farmacia/solicitudes", None, "text=Pedidos de Farmacia"),
     ["Escribe parte de la clave o del nombre (o escanea una caja) y elige el medicamento.",
      "Elige <b>cajita</b> o <b>caja grande</b>, y cuántas. Da <b>Agregar</b>.",
      "Revisa el <b>Carrito</b> y da <b>Enviar pedido a Almacén</b>.",
      "En <b>Pedidos de Farmacia</b> ves cómo va cada pedido: Pendiente, Parcial, Atendido."],
     ["Con el teclado: ↑ ↓ para moverte, Enter para agregar, Esc para cerrar.",
      "Si alguien ya pidió esa clave y Almacén no la surte, te avisa para no pedirla dos veces.",
      "¿Ya no lo necesitas? Mientras Almacén no lo surta: <b>Cancelar</b>. Si ya surtió una parte: <b>Cancelar lo pendiente del pedido</b>."], "07"),
    ("Abasto e inventario", "Recepción de despachos", "Abasto e inventario › Recepción de despachos",
     "Confirmar lo que de verdad llegó de Almacén.",
     ("/farmacia/inventario/recepcion", None, None),
     ["Elige el despacho que llegó.", "Revisa y escanea lo que llegó.",
      "Si llegó de menos, de más o dañado, anota la <b>diferencia</b> y su motivo.", "Da clic en <b>Confirmar recepción</b>."],
     ["<b>Hasta que lo confirmas, no suma</b> a las existencias de Farmacia.",
      "Las cantidades vienen en cajas; SICOMED las pasa a piezas solo."], "08"),
    ("Abasto e inventario", "Devolución de stock (alta)", "Abasto e inventario › Devolución de stock (alta)",
     "Regresar al inventario lo que vuelve de Ventanilla, Quimio u Hospitalización.",
     ("/farmacia/inventario/altas", None, "text=1. Con paciente"),
     ["<b>Con paciente</b>: busca lo que se le surtió (fechas, paciente, expediente o receta) y elige lo que regresó.",
      "<b>Sin paciente</b>: si no sabes de quién es, agrégalo por clave.",
      "Escribe por qué regresa (ej. alta del paciente).", "Da <b>Verificar →</b> y termina. Sale la <b>hoja de alta</b>."],
     ["En <b>Altas de hoy</b> ves todo lo regresado en el día."], "09"),
    ("Abasto e inventario", "Entrada directa", "Abasto e inventario › Entrada directa",
     "Meter al inventario lo que llegó sin despacho en el sistema (mientras Almacén no use SICOMED).",
     ("/farmacia/inventario/entrada-directa", None, "[placeholder='Escanea y presiona Enter']"),
     ["<b>Escanea</b> la caja. Si el código es GS1, el lote y la caducidad se llenan solos. Si no trae código: búscala por clave o nombre.",
      "SICOMED pregunta <b>¿De qué lote es la caja?</b> con los lotes que ya hay de esa clave: toca el de la caja y solo pon la cantidad. "
      "Si es nuevo, da <b>Es otro lote</b> y escríbelo como viene en la caja.",
      "Si son muchas, puedes pegar una lista: clave | lote | caducidad | piezas.",
      "Escribe las <b>piezas</b> y el <b>estante</b> (ej. A3).", "Revisa <b>Lo que va a entrar</b> y guarda."],
     ["Si escribes un lote parecido a uno que ya existe (ej. W26M502 y W26M502 SAEAC), SICOMED te avisa: revisa que no sea el mismo.",
      "Completa lo que quede en <b>Pendientes de estante y código</b>."], "17"),
    ("Abasto e inventario", "Existencias", "Abasto e inventario › Existencias",
     "Ver qué hay en Farmacia, dónde está y qué debe salir primero.",
     ("/farmacia/inventario/existencias", None, "main button:has-text('Por caducar')"),
     ["Filtra: Todos, <b>Salen primero</b>, Por caducar o Vencidos.",
      "Busca por clave, medicamento, lote o código de barras (o escanea).",
      "<b>Estante</b>: dónde está. Si lo mueves, da <b>Cambiar</b>.",
      "<b>Corregir</b>: si el lote, la caducidad o las piezas se capturaron mal. Escribe por qué.",
      "<b>Dar de baja</b>: para daños y extravíos de ese lote."],
     ["Es independiente del inventario de Almacén.",
      "Toda corrección guarda el antes y el después, quién y cuándo."], "10"),
    ("Abasto e inventario", "Caducados y mermas", "Abasto e inventario › Caducados y mermas",
     "Ver lo que salió del inventario por caducidad o daño, y entregarlo a Almacén.",
     ("/farmacia/inventario/bajas", None, "button:has-text('Crear acta y entregar a Almacén')"),
     ["Marca lo que vas a entregar físicamente a Almacén.", "Da clic en <b>Crear acta y entregar a Almacén</b>.",
      "Abajo filtras por caducados, daños y extravíos, y fechas.",
      "¿Un acta se hizo por error? Da <b>↩ Deshacer</b>, escribe por qué y da <b>Deshacer acta</b>: sus lotes vuelven a pendientes de entregar."],
     ["Lo que caduca pasa <b>solo</b> a esta lista a las 00:00 del día que caduca, y ya no se puede entregar. "
      "Pero hay que <b>sacarlo del estante</b>."], "11"),

    # ---------------- PARTE 5 ----------------
    ("Consultas y cierre", "Hojas de baja", "Consultas y cierre › Hojas de baja",
     "Buscar todo lo surtido y volver a imprimir hojas.",
     ("/farmacia/hojas-baja", _buscar_hojas, None),
     ["Elige <b>Desde</b> y <b>Hasta</b>, el área y el usuario, o busca un paciente.", "Da clic en <b>Buscar</b>.",
      "En cada renglón: <b>🖨 Hoja de baja</b> para reimprimir, y <b>Cambiar fecha</b> si se registró con la fecha equivocada."],
     ["El <b>censo</b> del periodo se descarga en Excel o PDF."], "12"),
    ("Consultas y cierre", "Baja en Intelisis", "Consultas y cierre › Baja en Intelisis",
     "Juntar lo entregado del día para dar <b>una sola</b> baja por volumen en Intelisis.",
     ("/farmacia/baja-intelisis", None, None),
     ["Elige el día (o Desde y Hasta).", "Imprime o descarga en Excel el resumen.",
      "Captura en Intelisis lo de <b>Consumo de pacientes</b> como \"Consumo Farmacia\".",
      "Escribe el folio del movimiento de Intelisis y marca <b>Dado de baja en Intelisis</b>.",
      "Da clic en <b>Verificar con Intelisis</b>: compara y marca diferencias."],
     ["<b>SICOMED no escribe en Intelisis</b>: la baja la captura la persona responsable.",
      "Lo de Hospitalización y Quirófano ya va en la baja de su área: no lo captures dos veces.",
      "El aviso de arriba dice qué días todavía falta dar de baja."], "13"),
    ("Consultas y cierre", "Trazabilidad", "Consultas y cierre › Trazabilidad",
     "Seguir el recorrido de un medicamento, un lote o un paciente (ej. una alerta sanitaria).",
     ("/farmacia/trazabilidad", _traza, None),
     ["Busca por medicamento, clave, lote, expediente, nombre o CURP, o escanea la caja.",
      "Da <b>Buscar</b>: sale el recorrido y, en <b>Entregas</b>, a quién se le dio."],
     ["Cada consulta queda registrada con tu usuario, fecha y hora."], "14"),
]

REPORTES = [
    ("Existencias", "Reporte de inventario (PDF / Excel)", "Todo lo que hay por clave, lote y caducidad. Para un conteo o para entregar cuentas."),
    ("Existencias", "Próximos a caducar (Excel)", "Lo que caduca pronto. Para sacarlo primero y avisar a tiempo."),
    ("Caducados y mermas", "Reporte PDF / Excel · 🖨 Acta", "Lo caducado y dañado, con espacio para firmas y sello. Va con el acta a Almacén."),
    ("Hojas de baja", "Censo (Excel / PDF)", "Todo lo surtido en un periodo, por área y usuario: cuánto se entregó y a quién."),
    ("Hojas de baja", "🖨 Hoja de baja", "Reimprimir la hoja de un surtido (si se perdió o falta una firma)."),
    ("Baja en Intelisis", "Imprimir / Descargar Excel", "El resumen del día que se captura en Intelisis."),
    ("Trazabilidad", "Descargar reporte (PDF) / Excel", "A quién se le entregó un lote. Para alertas sanitarias."),
    ("Quirófano: catálogo", "Vale PDF / Excel", "El listado de lo que debe traer cada caja."),
    ("Solicitudes a Almacén", "🖨 Vale / Excel", "El comprobante de un pedido a Almacén."),
    ("Quimioterapia", "🖨 Imprimir todas · Su hoja", "Todas las solicitudes de la lista en papel, o una sola."),
    ("Hospitalización", "🖨 Imprimir (paso 1) · hojas al finalizar", "Las indicaciones de los pacientes y sus hojas de baja."),
]

DEVOLVER = [
    ("Un paciente de <b>Ventanilla</b> regresa medicamento.", "Ventanilla › <b>Devoluciones</b>"),
    ("Un paciente de <b>Hospitalización</b> se fue o no se le aplicó.", "Hospitalización › Surtidos del día › <b>↩ Devolver medicamento</b>. "
     "Si no has finalizado el carrito: ⋯ › <b>Sacar</b>."),
    ("Regresa algo de <b>Quimio</b>, o no sabes de qué paciente es.", "Abasto e inventario › <b>Devolución de stock (alta)</b>"),
    ("Regresa algo de <b>Quirófano</b>.", "Quirófano: cajas › <b>Recibir</b>: escribe cuántas regresaron."),
    ("Pediste a <b>Almacén</b> y ya no lo necesitas.", "Solicitudes a Almacén › <b>Cancelar</b> (o Cancelar lo pendiente del pedido)."),
    ("Llegó de Almacén algo <b>distinto</b> a lo despachado.", "Recepción de despachos: anota la <b>diferencia</b> antes de confirmar."),
    ("Algo <b>caducó o se dañó</b> en Farmacia.", "Existencias › <b>Dar de baja</b> (daño) y Caducados y mermas › <b>Crear acta</b>."),
]

PREGUNTAS = [
    ("¿Cómo registro una entrega de días atrás? (debió ser el día 4 y hoy es 12)",
     "Haz la entrega normal en Entrega con receta y, antes de confirmar, cambia la <b>Fecha del surtido</b> al día 4. "
     "Si ese día ya se dio de baja en Intelisis, revísalo otra vez en Baja en Intelisis."),
    ("¿Cómo registro medicamento que me regresaron?", "Depende del área: mira la tabla de la página anterior."),
    ("Un paciente sigue internado pero cambió de cama. ¿Cómo surto lo de días anteriores?",
     "SICOMED sigue al <b>paciente</b>, no a la cama. Búscalo en su cama actual (o en Buscar paciente en todas las áreas). "
     "En el carrito, abre <b>🕘 Historial</b> en su tarjeta, elige lo del día que se le debe y se agrega con esa fecha. Escanea y <b>Finalizar</b>."),
    ("¿Cómo surto todo un servicio de Hospitalización?",
     "Mapa › elige el área › <b>🛒 Surtir</b> › no marques a nadie › <b>Surtir a todos</b> › escanea o S.S.E. › <b>Finalizar</b> › <b>Surtir e imprimir</b>."),
    ("El paciente ya se dio de alta. ¿Cómo registro lo que consumió?",
     "Da clic en la cama donde estuvo › <b>Estuvieron en esta cama</b> (últimos 15 días) › clic en el paciente › marca <b>Surtir</b> y las piezas › "
     "<b>Lo consumió el día</b> › <b>Registrar</b>."),
    ("El médico escribió mal la clave. ¿Qué hago?",
     "Internado, lo de hoy: en el carrito, ⋯ del renglón › <b>Cambiar clave</b>. Días anteriores o ya se fue: <b>🕘 Historial</b> › ⋯ › <b>Cambiar clave</b>. "
     "SICOMED pregunta si es solo para ese paciente o para todos."),
    ("¿Cómo agrego un aditivo a una solución?",
     "Internado, hoy: ⋯ del renglón de la solución › <b>Surtir aditivo</b>. Días anteriores: <b>🕘 Historial</b> › ⋯ › <b>+ Aditivo</b>, con su fecha. "
     "Ya se fue: en su historial, <b>+ Aditivo</b> (se guarda junto con Registrar)."),
    ("Quimio: la dosis es 420 mg, entrego 2 frascos de 200 y los 20 mg salen de uno guardado. No me deja avanzar.",
     "Deja las piezas en 2 y marca <b>El resto sale de un remanente guardado</b>. Ya te deja registrar, "
     "y queda anotado que esos 20 mg salieron del remanente."),
    ("Quimio: dos pacientes con el mismo medicamento comparten un frasco. ¿Cómo lo registro?",
     "Al que le <b>sobra</b> (ej. 480 mg con 5 frascos de 100: sobran 20 mg), marca <b>Se guarda</b>. "
     "Al que se <b>completa</b> con ese sobrante (ej. 120 mg con 1 frasco), pon sus piezas y marca "
     "<b>El resto sale de un remanente guardado</b>. Así salen solo los frascos que se usaron (6 en lugar de 7). Video 20."),
]

NO_HACE = [
    ("Escribir en Intelisis.", "El responsable captura la baja por volumen, anota el folio, marca \"Dado de baja\" y verifica."),
    ("Revisar si la receta está bien.", "El químico revisa la receta, la dosis, el alto riesgo y las duplicidades."),
    ("Ver las cajas del estante.", "Si mueves una caja, cambia su estante. Si se daña o se pierde: Dar de baja con motivo."),
    ("Revisar el lote cuando no escaneas.", "Con S.S.E. o Entregar sin escanear, entrega el lote que caduca primero."),
    ("Recibir solo lo de Almacén.", "Hay que contar, anotar diferencias y Confirmar recepción."),
    ("Saber si el medicamento se aplicó.", "Si no se aplicó o el paciente se fue, hay que devolverlo."),
    ("Sacar los caducados del estante.", "Los quita del inventario a las 00:00, pero hay que retirarlos y entregarlos con acta."),
    ("Recoger firmas.", "Hojas de baja, de alta, actas y vales se imprimen y se firman en papel."),
]

PALABRAS = [
    ("FEFO", "Sale primero lo que caduca primero."), ("Lote", "El número que trae la caja y que agrupa piezas con la misma caducidad."),
    ("S.S.E.", "Surtir sin escanear: solo si la caja no trae código."), ("Baja por volumen", "Una sola baja al día en Intelisis con todo lo entregado."),
    ("Hoja de baja", "Papel que firma el paciente o el servicio por lo que recibió."), ("Hoja de alta", "Papel de lo que regresa al inventario."),
    ("Merma", "Lo que se pierde: dañado, desechado o extraviado."), ("A destiempo", "Registrar después, con la fecha real en que se entregó."),
    ("Egresado", "Paciente que ya salió del hospital."), ("Intelisis", "El otro sistema del hospital, de donde vienen pacientes y recetas."),
]

VIDEOS = ["Entrega con receta", "Recetas parciales", "Devoluciones (Ventanilla)", "Hospitalización: mapa y carrito", "Quimioterapia",
          "Quirófano: cajas y catálogo", "Solicitudes a Almacén", "Recepción de despachos", "Devolución de stock (alta)", "Existencias",
          "Caducados y mermas", "Hojas de baja", "Baja en Intelisis", "Trazabilidad", "¿Cómo devuelvo o cancelo? Cada caso",
          "Tiempo real y a destiempo", "Entrada directa", "Preguntas frecuentes", "Reportes",
          "Quimio: compartir frascos entre dos pacientes"]


def foto(pg, captura):
    ruta, acciones, recuadro = captura
    try:
        pg.goto(URL + ruta)
        pg.wait_for_load_state("networkidle")
        pg.wait_for_timeout(1200)
        if acciones:
            acciones(pg)
        pg.evaluate("() => { const c = document.getElementById('tut-cursor'); if (c) c.style.display = 'none'; }")  # sin el cursor de los videos
        if recuadro:
            caja = pg.locator(recuadro).first
            caja.scroll_into_view_if_needed()
            pg.evaluate("r => window.__caja(r)", caja.bounding_box())
            pg.wait_for_timeout(400)
        return base64.b64encode(pg.screenshot(type="jpeg", quality=85)).decode()
    except Exception as e:  # una captura que falla no detiene el manual
        print("Sin captura para", ruta, "-", str(e).splitlines()[0])
        return None


def lista(items, numerada=True):
    tag = "ol" if numerada else "ul"
    return f"<{tag}>" + "".join(f"<li>{x}</li>" for x in items) + f"</{tag}>"


def html(fotos: list) -> str:
    cuerpo, parte_actual, n = [], None, 0
    for (parte, titulo, menu, para, _, pasos, ojo, video), img in zip(SECCIONES, fotos):
        n += 1
        if parte != parte_actual:
            parte_actual = parte
            cuerpo.append(f'<div class="parte">PARTE · {parte.upper()}</div>')
        cuerpo.append(f'''<section><div class="etiqueta">{n} · {parte.upper()}</div><h1>{titulo}</h1>
          <div class="menu">📍 {menu}</div><p class="para"><b>¿Para qué sirve?</b> {para}</p>
          {f'<img src="data:image/jpeg;base64,{img}">' if img else ''}
          <h2>✅ Pasos</h2>{lista(pasos)}
          {('<div class="ojo"><b>⚠️ Ojo</b>' + lista(ojo, False) + '</div>') if ojo else ''}
          {f'<div class="video">🎬 Video {video}</div>' if video else ''}</section>''')
    especiales = f'''
    <div class="parte">PARTE · CASOS ESPECIALES</div>
    <section class="sigue"><div class="etiqueta">CASOS ESPECIALES</div><h1>¿Cómo devuelvo o cancelo?</h1>
      <p class="para">Cada caso tiene su pantalla. Si usas la correcta, el inventario y la baja en Intelisis cuadran solos.</p>
      <table><tr><th>Si pasa esto…</th><th>…hazlo aquí</th></tr>{''.join(f"<tr><td>{a}</td><td>{b}</td></tr>" for a, b in DEVOLVER)}</table>
      <div class="ojo"><b>⚠️ Ojo</b><ul><li>Nunca "acomodes" el inventario con una entrega falsa o una baja sin motivo. Usa la pantalla del caso.</li></ul></div>
      <div class="video">🎬 Video 15</div></section>
    <section><div class="etiqueta">CASOS ESPECIALES</div><h1>Tiempo real y a destiempo</h1>
      <p class="para"><b>Tiempo real</b> (lo normal): registras en el momento en que entregas, escaneando.
      <b>A destiempo</b>: entregaste y no se registró ese día (se fue la luz, no había red, una urgencia). Se registra después, <b>con la fecha real</b>.</p>
      <table><tr><th>Dónde</th><th>Cómo poner la fecha real</th></tr>
      <tr><td>Ventanilla</td><td><b>Fecha del surtido</b>, antes de Confirmar entrega.</td></tr>
      <tr><td>Hospitalización</td><td>En el carrito, <b>de la fecha:</b> (todo el carrito). Una cama o un renglón: ⋯ › <b>Cambiar fecha</b>. Paciente que se fue: <b>Lo consumió el día</b>.</td></tr>
      <tr><td>Quimioterapia</td><td><b>Fecha del surtido</b> en la confirmación, antes de Sí, registrar.</td></tr>
      <tr><td>Ya quedó con fecha equivocada</td><td>Hojas de baja › <b>Cambiar fecha</b>.</td></tr></table>
      <div class="ojo"><b>⚠️ Ojo</b><ul><li>Desde el 1 de enero de este año hasta hoy. Nunca una fecha futura.</li>
      <li>Si ese día ya se dio de baja en Intelisis, revísalo otra vez en Baja en Intelisis.</li></ul></div>
      <div class="video">🎬 Video 16</div></section>
    <section><div class="etiqueta">CASOS ESPECIALES</div><h1>Preguntas frecuentes</h1>
      {''.join(f'<div class="pregunta"><b>{i}. {q}</b><p>{r}</p></div>' for i, (q, r) in enumerate(PREGUNTAS, 1))}
      <div class="video">🎬 Video 18</div></section>
    <section><div class="etiqueta">CASOS ESPECIALES</div><h1>Reportes: cuáles hay y para qué sirven</h1>
      <p class="para">Regla fácil: si lo vas a <b>firmar o archivar</b>, PDF. Si lo vas a <b>revisar o sumar</b>, Excel.</p>
      <table><tr><th>Pantalla</th><th>Reporte</th><th>Para qué sirve</th></tr>{''.join(f"<tr><td>{a}</td><td><b>{b}</b></td><td>{c}</td></tr>" for a, b, c in REPORTES)}</table>
      <div class="video">🎬 Video 19</div></section>
    <section><div class="etiqueta">CASOS ESPECIALES</div><h1>Lo que SICOMED no hace</h1>
      <p class="para">SICOMED registra, calcula y avisa. Revisar y decidir sigue siendo trabajo de las personas.</p>
      <table><tr><th>SICOMED no puede…</th><th>Por eso tú…</th></tr>{''.join(f"<tr><td>{a}</td><td>{b}</td></tr>" for a, b in NO_HACE)}</table></section>
    <section><div class="etiqueta">AL FINAL</div><h1>Palabras que vas a oír</h1>
      <table>{''.join(f"<tr><td><b>{a}</b></td><td>{b}</td></tr>" for a, b in PALABRAS)}</table>
      </section><section><div class="etiqueta">AL FINAL</div><h1>Videos de capacitación</h1>
      <p class="para">Videos narrados de cada tema (de 1½ a 8 minutos).</p>
      <table class="videos">{''.join(f"<tr><td>{i:02d}</td><td>{t}</td></tr>" for i, t in enumerate(VIDEOS, 1))}</table></section>'''
    return f"""<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><style>
@page {{ size: Letter; margin: 14mm 15mm; }}
body {{ font-family: system-ui, -apple-system, 'Segoe UI', sans-serif; color: #2a2125; font-size: 10.5pt; line-height: 1.42; }}
.portada {{ height: 245mm; display: flex; flex-direction: column; justify-content: center; text-align: center;
  background: radial-gradient(circle at 30% 20%, #7d2342 0%, #5f1630 55%, #3d0c1f 100%); color: #fff; border-radius: 6mm; }}
.portada img {{ height: 22mm; width: auto; margin: 0 auto 10mm; border: 0; }}
.chico {{ letter-spacing: .3em; color: #e9d49a; font-size: 10pt; }}
.portada h1 {{ font-size: 44pt; margin: 4mm 0; color: #fff; border: 0; }}
.linea {{ width: 70mm; height: 1.2mm; background: #b08d3c; margin: 3mm auto 8mm; }}
.portada .sub {{ font-size: 18pt; font-weight: 600; }}
.parte {{ page-break-before: always; background: #5f1630; color: #fff; font-weight: 700; letter-spacing: .2em; font-size: 10pt;
  padding: 2.5mm 4mm; border-radius: 2mm; margin-bottom: 4mm; }}
section {{ page-break-before: always; }}
.parte + section, section.sigue {{ page-break-before: avoid; }}
h1 {{ color: #5f1630; font-size: 20pt; border-bottom: 1mm solid #b08d3c; padding-bottom: 2mm; margin: 0 0 3mm; }}
h2 {{ color: #5f1630; font-size: 13pt; margin: 4mm 0 1mm; }}
.etiqueta {{ color: #b08d3c; font-weight: 700; letter-spacing: .15em; font-size: 9pt; }}
.menu {{ display: inline-block; background: #f3ebee; color: #5f1630; padding: 1mm 3mm; border-radius: 2mm; font-size: 10pt; }}
.para {{ font-size: 12pt; margin: 3mm 0; }}
section > img {{ display: block; width: 82%; margin: 2mm auto; border: .3mm solid #d9c9cf; border-radius: 2mm; }}
ol li, ul li {{ margin: 1.2mm 0; }}
.ojo {{ background: #fbf3dd; border-left: 1.4mm solid #b08d3c; padding: 2mm 4mm; margin: 3mm 0; }}
.ojo ul {{ margin: 1mm 0; padding-left: 5mm; }}
.video {{ display: inline-block; background: #5f1630; color: #fff; padding: 1.2mm 4mm; border-radius: 10mm; font-weight: 600; font-size: 10pt; }}
table {{ width: 100%; border-collapse: collapse; margin: 2mm 0 4mm; font-size: 10.5pt; }}
th {{ background: #5f1630; color: #fff; text-align: left; padding: 2mm; }}
td {{ border-bottom: .3mm solid #e4d7dc; padding: 2mm; vertical-align: top; }}
tr:nth-child(even) td {{ background: #faf5f7; }}
.videos td:first-child {{ width: 10mm; font-weight: 700; color: #5f1630; }}
.pregunta {{ margin: 0 0 3.5mm; }} .pregunta p {{ margin: 1mm 0 0 5mm; }}
.indice li {{ margin: 1.5mm 0; font-size: 12pt; }}
</style></head><body>
<div class="portada">
  <img src="{URL}/logo-hraeo-blanco.png">
  <div class="chico">SISTEMA DE CONTROL DE MEDICAMENTOS</div>
  <h1>SICOMED</h1><div class="linea"></div>
  <div class="sub">Manual de Farmacia</div>
  <div class="chico" style="margin-top:12mm">HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA · DICIEMBRE 2026</div>
</div>
<section><div class="etiqueta">ANTES DE EMPEZAR</div><h1>Cómo usar este manual</h1>
  <p class="para">Cada pantalla tiene su página, siempre igual:</p>
  <ul class="indice"><li>📍 <b>Dónde está</b> en el menú.</li><li><b>¿Para qué sirve?</b> en una línea.</li>
  <li>Una <b>foto</b> de la pantalla; el <b>recuadro rojo</b> marca lo más importante.</li>
  <li>✅ <b>Pasos</b>, en orden.</li><li>⚠️ <b>Ojo</b>: lo que hay que cuidar.</li><li>🎬 El <b>video</b> donde lo ves funcionando.</li></ul>
  <h2>Partes del manual</h2>
  <ol class="indice"><li><b>Empezar</b>: entrar, contraseña, políticas, Inicio, menú y salir.</li>
  <li><b>Ventanilla</b>: entregas con receta, recetas parciales y devoluciones.</li>
  <li><b>Atención en piso</b>: Hospitalización, Quimioterapia y Quirófano.</li>
  <li><b>Abasto e inventario</b>: pedidos, recepción, devoluciones al inventario, entrada directa, existencias y caducados.</li>
  <li><b>Consultas y cierre</b>: hojas de baja, baja en Intelisis y trazabilidad.</li>
  <li><b>Casos especiales</b>: cómo devolver, registrar a destiempo, preguntas frecuentes, reportes y lo que SICOMED no hace.</li></ol>
  <div class="ojo"><b>⚠️</b> Los nombres de pacientes y médicos de las fotos son <b>inventados</b>.</div></section>
{''.join(cuerpo)}{especiales}
</body></html>"""


with sync_playwright() as p:
    nav = p.chromium.launch()
    ctx = nav.new_context(viewport={"width": 1536, "height": 864}, device_scale_factor=1.25, locale="es-MX")
    ctx.add_init_script(f"""try {{ if (!location.pathname.startsWith('/login')) {{
        localStorage.setItem('hraeo.token', {json.dumps(_token('farmacia', 'FARMACIA'))});
        localStorage.setItem('hraeo.session', {json.dumps(json.dumps(SESION))});
        localStorage.setItem('hraeo.actividad', String(Date.now())); }} }} catch (e) {{}}""" + PRIVACIDAD_JS + AYUDAS_JS)
    pagina = ctx.new_page()
    fotos = []
    for seccion in SECCIONES:
        if seccion[4] and seccion[4][0] == "/login":  # el login se ve sin sesión
            pagina.goto(URL + "/farmacia")
            pagina.evaluate("() => localStorage.clear()")
        fotos.append(foto(pagina, seccion[4]) if seccion[4] else None)
    pagina.set_content(html(fotos), wait_until="networkidle")
    pagina.pdf(path=str(DESTINO), format="Letter", print_background=True)
    nav.close()
print("Manual listo:", DESTINO)
