import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';
import { MovimientoSalida, TIPO_SALIDA_TEXTO, formatoCaducidad } from '../../solicitudes-almacen';
import { folioPedido, type ValePedido } from '../../almacen-api';
import { anotar } from '../../../shared/reporte-excel';

export const GUINDA: [number, number, number] = [97, 18, 50];
export const DORADO: [number, number, number] = [165, 127, 44];
export const GRIS: [number, number, number] = [111, 114, 113];
export const MARGEN = 16;

export type Documento = jsPDF & { lastAutoTable: { finalY: number } };

type OpcionesTabla = Parameters<typeof autoTable>[1];

/** Dibuja una tabla del reporte y la anota para el Excel (mismas columnas, filas, total y color de encabezado). */
export function tabla(doc: Documento, opciones: OpcionesTabla): void {
  const o = opciones as { head?: unknown[][]; body?: unknown[][]; foot?: unknown[][]; headStyles?: { fillColor?: [number, number, number] }; theme?: string };
  if (o.head?.length) {
    anotar(doc, { tipo: 'tabla', head: o.head[0] as never, body: (o.body ?? []) as never, foot: o.foot?.[0] as never, color: o.headStyles?.fillColor });
  }
  autoTable(doc, opciones);
}

// Estilo de las tablas de los reportes (guinda y dorado), para que todos se vean igual.
export const ESTILO_TABLA = {
  theme: 'grid' as const,
  styles: { fontSize: 8.5, cellPadding: 2, lineColor: [228, 221, 211] as [number, number, number], lineWidth: 0.2, textColor: [43, 43, 43] as [number, number, number] },
  headStyles: { fillColor: [97, 18, 50] as [number, number, number], textColor: 255, fontStyle: 'bold' as const },
  alternateRowStyles: { fillColor: [250, 248, 245] as [number, number, number] },
};

/**
 * Comprobante en PDF de las salidas elegidas. Cada salida a Farmacia se agrupa con
 * todas las entregas de su solicitud (también las de otros días), para que quede en
 * una sola hoja quién la pidió, quién la despachó y cuándo. Préstamos, transferencias,
 * canjes y caducados salen cada uno en su hoja.
 *
 * @param elegidas salidas marcadas en la tabla
 * @param historial todas las salidas conocidas, para completar cada solicitud
 * @param generadoPor nombre de quien descarga el comprobante
 * @param logo logo del hospital como data URL (ver cargarLogo); sin él solo va el texto
 */
export function armarComprobante(elegidas: MovimientoSalida[], historial: MovimientoSalida[], generadoPor: string, logo?: string): { doc: Documento; nombre: string } {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  const generado = new Date();
  const grupos = dibujarComprobante(doc, elegidas, historial, logo);
  pies(doc, generado, generadoPor);
  return { doc, nombre: nombreArchivo(grupos, generado) };
}

/**
 * Al terminar un despacho: el comprobante de salida (se queda en Almacén, con el sello) y, si es de un pedido,
 * su vale (para Farmacia), en un solo PDF para imprimir y firmar de una vez.
 */
export function armarDespacho(salidas: MovimientoSalida[], historial: MovimientoSalida[], vale: { folio: string; datos: ValePedido } | null,
                              generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  dibujarComprobante(doc, salidas, historial, logo);
  if (vale) {
    doc.addPage();
    dibujarVale(doc, vale.folio, vale.datos, logo);
  }
  pies(doc, new Date(), generadoPor);
  return doc;
}

/**
 * Muestra el PDF en una pestaña para imprimirlo (⌘P o el botón de imprimir del visor). Un marco oculto no sirve:
 * Safari imprime las hojas en blanco. Si el navegador bloquea la pestaña, se descarga el PDF.
 */
export function imprimirPdf(doc: Documento, ventana: Window | null = null, archivo = 'despacho.pdf'): void {
  const url = URL.createObjectURL(doc.output('blob'));
  if (ventana && !ventana.closed) {
    ventana.location.href = url;
  } else if (!window.open(url, '_blank')) {
    doc.save(archivo);
  }
  // La pestaña sigue usando el PDF un rato; se libera después.
  setTimeout(() => URL.revokeObjectURL(url), 10 * 60_000);
}

function dibujarComprobante(doc: Documento, elegidas: MovimientoSalida[], historial: MovimientoSalida[], logo?: string): MovimientoSalida[][] {
  // Un comprobante por pedido con todas sus claves y lotes; las solicitudes sueltas (de antes de los pedidos), una
  // por solicitud; préstamos, transferencias, canjes y caducados, cada uno en su hoja.
  const grupos: MovimientoSalida[][] = [];
  const vistos = new Set<string>();
  for (const salida of ordenarPorFecha(elegidas)) {
    const llave = salida.pedidoId != null ? `P${salida.pedidoId}` : salida.solicitudId != null ? `S${salida.solicitudId}` : null;
    if (llave === null) {
      grupos.push([salida]);
    } else if (!vistos.has(llave)) {
      vistos.add(llave);
      grupos.push(ordenarPorFecha(historial.filter((otra) =>
        salida.pedidoId != null ? otra.pedidoId === salida.pedidoId : otra.solicitudId === salida.solicitudId)));
    }
  }

  grupos.forEach((grupo, indice) => {
    if (indice > 0) doc.addPage();
    let y = encabezado(doc, grupo[0], logo);
    if (grupo[0].pedidoId != null) {
      y = datosPedido(doc, grupo, y);
      y = tablaPedido(doc, grupo, y);
    } else {
      y = grupo[0].solicitudId != null ? datosSolicitud(doc, grupo, y) : datosMovimiento(doc, grupo[0], y);
      y = tablaEntregas(doc, grupo, y);
    }
    y = leyenda(doc, grupo, y, logo);
    firmas(doc, grupo, y, logo);
  });
  return grupos;
}

function datosPedido(doc: Documento, grupo: MovimientoSalida[], y: number): number {
  const primera = grupo[0];
  const claves = new Set(grupo.map((s) => s.clave)).size;
  const cajas = grupo.reduce((total, s) => total + s.cajas, 0);
  return bloqueDatos(doc, 'Pedido de Farmacia', y, [
    ['Pedido', folioPedido(primera.pedidoId!)],
    ['Solicitó (Farmacia)', primera.solicitadoPor ?? 'Sin dato'],
    ['Fecha y hora del pedido', primera.fechaSolicitud ? fechaHora(primera.fechaSolicitud) : 'Sin dato'],
    ['Claves entregadas', String(claves)],
    ['Cajas entregadas', String(cajas)],
  ]);
}

/** Todas las claves del pedido con sus lotes, ubicaciones y cajas, en una sola tabla. */
function tablaPedido(doc: Documento, grupo: MovimientoSalida[], y: number): number {
  subtitulo(doc, 'Entregas de Almacén', y);
  const ordenadas = [...grupo].sort((a, b) => a.clave.localeCompare(b.clave) || a.fecha.localeCompare(b.fecha));
  const total = grupo.reduce((suma, s) => suma + s.cajas, 0);
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Clave', 'Medicamento', 'Lote', 'Caducidad', 'Ubicación', 'Cajas', 'Fecha y hora', 'Despachó']],
    body: ordenadas.map((s) => [s.clave, s.nombreGenerico.length > 60 ? s.nombreGenerico.slice(0, 58).trimEnd() + '…' : s.nombreGenerico,
      s.lote, formatoCaducidad(s.caducidad), s.ubicacion, String(s.cajas), fechaHora(s.fecha), s.usuario || 'Sin dato']),
    foot: [['', '', '', '', 'Total', { content: String(total), styles: { halign: 'right' } }, '', '']],
    ...ESTILO_TABLA,
    footStyles: { fillColor: [246, 233, 237], textColor: GUINDA, fontStyle: 'bold' },
    columnStyles: { 1: { cellWidth: 42 }, 5: { halign: 'right' } },
  });
  return doc.lastAutoTable.finalY + 10;
}

export function descargarComprobante(elegidas: MovimientoSalida[], historial: MovimientoSalida[], generadoPor: string, logo?: string): void {
  const { doc, nombre } = armarComprobante(elegidas, historial, generadoPor, logo);
  doc.save(nombre);
}

/**
 * HU39: vale de un pedido de Farmacia en una sola hoja: lo que Almacén entregó (lotes, ubicaciones, cajas) y lo que
 * no se surtió con su motivo, y las firmas de quien entregó y quien recibe. Lo imprimen Almacén y Farmacia.
 *
 * @param folio folio visible del pedido (PED-0012)
 */
const TITULO_VALE = 'Vale de despacho de pedido';

// En el catálogo la descripción trae toda la fórmula; en el vale basta el principio para reconocerlo (la clave es la que manda).
function corto(texto: string): string {
  return texto.length > 70 ? texto.slice(0, 68).trimEnd() + '…' : texto;
}

export function armarValePedido(folio: string, vale: ValePedido, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  dibujarVale(doc, folio, vale, logo);
  pies(doc, new Date(), generadoPor);
  return doc;
}

function dibujarVale(doc: Documento, folio: string, vale: ValePedido, logo?: string): void {
  // Las entregas como salidas, para reusar las firmas y el encabezado al cambiar de hoja.
  const salidas: MovimientoSalida[] = vale.entregado.map((e, i) => ({
    id: i, tipo: 'FARMACIA', fecha: e.fecha, usuario: e.despacho ?? '', folio, solicitudId: vale.pedidoId, clave: e.clave,
    nombreGenerico: e.medicamento, lote: e.lote, caducidad: e.caducidad, ubicacion: e.ubicacion, cajas: e.cajas,
    solicitadoPor: vale.solicitadoPor ?? undefined, fechaSolicitud: vale.fechaPedido, pedidoId: vale.pedidoId,
  }));
  const referencia: MovimientoSalida = salidas[0] ?? {
    id: 0, tipo: 'FARMACIA', fecha: vale.fechaPedido, usuario: '', folio, solicitudId: vale.pedidoId, clave: '', nombreGenerico: '',
    lote: '', caducidad: '', ubicacion: '', cajas: 0, solicitadoPor: vale.solicitadoPor ?? undefined,
  };
  let y = encabezadoBase(doc, TITULO_VALE, folio, 'Pedido de Farmacia', logo);
  const cajas = salidas.reduce((total, s) => total + s.cajas, 0);
  // Un pedido por paquete sin cajas anotadas aún no tiene cajas: no se suma ni se muestra como cajas.
  const sinCajas = (n: ValePedido['noSurtido'][number]) => !!n.paquetes && !n.cajasPorPaquete;
  const faltan = vale.noSurtido.filter((n) => !sinCajas(n)).reduce((total, n) => total + n.faltan, 0);
  y = bloqueDatos(doc, 'Pedido de Farmacia', y, [
    ['Solicitó (Farmacia)', vale.solicitadoPor ?? 'Sin dato'],
    ['Fecha y hora del pedido', fechaHora(vale.fechaPedido)],
    ['Claves entregadas', String(new Set(salidas.map((s) => s.clave)).size)],
    ['Cajas entregadas', String(cajas)],
    // Si se surtió todo, no se menciona lo no surtido.
    ...(vale.noSurtido.length ? [['Claves no surtidas o incompletas', `${vale.noSurtido.length} (faltan ${faltan} cajas)`] as [string, string]] : []),
  ]);
  subtitulo(doc, 'Entregas de Almacén', y);
  // Pedido por paquete: cuántos paquetes son esas cajas (o "No aplica" si se pidió en cajas).
  const paquete = (cajasEntregadas: number, cajasPorPaquete: number | null) =>
    cajasPorPaquete ? `${+(cajasEntregadas / cajasPorPaquete).toFixed(2)} (de ${cajasPorPaquete} cajas)` : 'No aplica';
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Clave', 'Medicamento', 'Lote', 'Caducidad', 'Ubicación', 'Paquete', 'Cajas', 'Despachó']],
    body: salidas.length
      ? salidas.map((s, i) => [s.clave, corto(s.nombreGenerico), s.lote, formatoCaducidad(s.caducidad), s.ubicacion,
        paquete(s.cajas, vale.entregado[i].cajasPorPaquete), String(s.cajas), s.usuario || 'Sin dato'])
      : [[{ content: 'Almacén todavía no entrega nada de este pedido.', colSpan: 8 }]],
    foot: [['', '', '', '', '', 'Total', { content: String(cajas), styles: { halign: 'right' } }, '']],
    ...ESTILO_TABLA,
    footStyles: { fillColor: [246, 233, 237], textColor: GUINDA, fontStyle: 'bold' },
    columnStyles: { 1: { cellWidth: 46 }, 6: { halign: 'right' } },
  });
  y = doc.lastAutoTable.finalY + 10;
  if (vale.noSurtido.length) {
    y = asegurarEspacio(doc, y, 30, referencia, logo, TITULO_VALE);
    subtitulo(doc, 'No surtido', y);
    tabla(doc, {
      startY: y + 3,
      margin: { left: MARGEN, right: MARGEN },
      head: [['Clave', 'Medicamento', 'Paquete', 'Pedidas', 'Surtidas', 'Faltan', 'Motivo']],
      body: vale.noSurtido.map((n) => [n.clave, corto(n.medicamento),
        n.paquetes ? `${n.paquetes} paq.` + (n.cajasPorPaquete ? ` × ${n.cajasPorPaquete}` : ' (sin anotar cajas)') : 'No aplica',
        sinCajas(n) ? '—' : String(n.pedidas), String(n.surtidas), sinCajas(n) ? '—' : String(n.faltan),
        n.motivo + (n.estatus === 'RECHAZADA' ? ' (no se surtirá)' : n.estatus === 'CANCELADA' ? ' (Farmacia la canceló)' : '')]),
      ...ESTILO_TABLA,
      headStyles: { fillColor: DORADO, textColor: 255, fontStyle: 'bold' },
      columnStyles: { 1: { cellWidth: 44 }, 3: { halign: 'right' }, 4: { halign: 'right' }, 5: { halign: 'right', fontStyle: 'bold' } },
    });
    y = doc.lastAutoTable.finalY + 10;
  }
  firmas(doc, salidas.length ? salidas : [referencia], y, logo, TITULO_VALE);
}

export function descargarValePedido(folio: string, vale: ValePedido, generadoPor: string, logo?: string): void {
  armarValePedido(folio, vale, generadoPor, logo).save(`vale-${folio}-${new Date().toLocaleDateString('en-CA')}.pdf`);
}

/** Lee el logo del hospital (public/logo-hraeo-gris.png) como data URL; undefined si no se pudo. */
export async function cargarLogo(): Promise<string | undefined> {
  try {
    const respuesta = await fetch('logo-hraeo-gris.png');
    if (!respuesta.ok) return undefined;
    const imagen = await respuesta.blob();
    return await new Promise((resolver) => {
      const lector = new FileReader();
      lector.onload = () => resolver(lector.result as string);
      lector.onerror = () => resolver(undefined);
      lector.readAsDataURL(imagen);
    });
  } catch {
    return undefined;
  }
}

// Proporción del logo (512 x 222 px).
const LOGO_ALTO = 15;
const LOGO_ANCHO = (LOGO_ALTO * 256) / 111;

function encabezado(doc: Documento, salida: MovimientoSalida, logo?: string): number {
  return encabezadoBase(doc, 'Comprobante de salida de Almacén', referencia(salida), TIPO_SALIDA_TEXTO[salida.tipo], logo);
}

/** Encabezado común de los reportes: logo, título, folio y tipo, con la franja guinda y dorada. */
export function encabezadoBase(doc: Documento, titulo: string, folio: string, tipo: string, logo?: string): number {
  anotar(doc, { tipo: 'titulo', titulo, folio, subtitulo: tipo, logo });
  const ancho = doc.internal.pageSize.getWidth();
  let x = MARGEN;
  if (logo) {
    doc.addImage(logo, 'PNG', MARGEN, 9, LOGO_ANCHO, LOGO_ALTO);
    doc.setDrawColor(228, 221, 211);
    doc.setLineWidth(0.3);
    x = MARGEN + LOGO_ANCHO + 6;
    doc.line(x - 3, 10, x - 3, 23);
  }

  doc.setTextColor(...GUINDA);
  doc.setFont('helvetica', 'bold');
  doc.setFontSize(14);
  doc.text(titulo, x, 15);
  doc.setTextColor(...GRIS);
  doc.setFont('helvetica', 'normal');
  doc.setFontSize(8.5);
  doc.text('Hospital Regional de Alta Especialidad de Oaxaca', x, 20.5);
  doc.text('Farmacia hospitalaria · Almacén de medicamentos', x, 24.5);

  // El folio usa el espacio que deja el título: se achica la letra y, si aun así no cabe, va en dos renglones.
  doc.setTextColor(...GUINDA);
  doc.setFont('helvetica', 'bold');
  const anchoTitulo = doc.setFontSize(14).getTextWidth(titulo);
  doc.setFont('helvetica', 'normal');
  const anchoSubtitulo = doc.setFontSize(8.5).getTextWidth('Hospital Regional de Alta Especialidad de Oaxaca');
  doc.setFont('helvetica', 'bold');
  const libre = ancho - MARGEN - (x + Math.max(anchoTitulo, anchoSubtitulo) + 8);
  let tamano = 13;
  while (tamano > 8 && doc.setFontSize(tamano).getTextWidth(folio) > libre) tamano -= 0.5;
  const renglones: string[] = doc.splitTextToSize(folio, libre);
  if (renglones.length > 3) renglones.splice(2, renglones.length, renglones[2].replace(/.{0,2}$/, '…'));
  const alto = (tamano / 72) * 25.4 * 1.15;
  doc.text(renglones, ancho - MARGEN, renglones.length > 1 ? 13.5 : 15, { align: 'right', lineHeightFactor: 1.15 });
  doc.setTextColor(...GRIS);
  doc.setFont('helvetica', 'normal');
  doc.setFontSize(8.5);
  doc.text(tipo, ancho - MARGEN, renglones.length > 1 ? 13.5 + alto * renglones.length + 1.5 : 20.5, { align: 'right' });

  doc.setFillColor(...GUINDA);
  doc.rect(MARGEN, 29, ancho - MARGEN * 2, 1.1, 'F');
  doc.setFillColor(...DORADO);
  doc.rect(MARGEN, 30.1, ancho - MARGEN * 2, 0.5, 'F');
  return 41;
}

// Si lo que sigue no cabe, continúa en otra hoja con el mismo encabezado.
function asegurarEspacio(doc: Documento, y: number, alto: number, salida: MovimientoSalida, logo?: string, titulo?: string): number {
  if (y + alto <= doc.internal.pageSize.getHeight() - 20) return y;
  doc.addPage();
  // El vale del pedido continúa con su propio título; el comprobante, con el de la salida.
  return titulo ? encabezadoBase(doc, titulo, salida.folio, 'Pedido de Farmacia', logo) : encabezado(doc, salida, logo);
}

function datosSolicitud(doc: Documento, grupo: MovimientoSalida[], y: number): number {
  const primera = grupo[0];
  const entregadas = grupo.reduce((total, salida) => total + salida.cajas, 0);
  const pedidas = primera.cantidadSolicitada;
  return bloqueDatos(doc, 'Solicitud de Farmacia', y, [
    ['Medicamento', `${primera.clave} · ${primera.nombreGenerico}`],
    ['Solicitó (Farmacia)', primera.solicitadoPor ?? 'Sin dato'],
    ['Fecha y hora de la solicitud', primera.fechaSolicitud ? fechaHora(primera.fechaSolicitud) : 'Sin dato'],
    ['Cajas solicitadas', pedidas != null ? String(pedidas) : 'Sin dato'],
    ['Cajas entregadas', pedidas != null ? `${entregadas} de ${pedidas}${entregadas < pedidas ? ` (faltan ${pedidas - entregadas})` : ' (completa)'}` : String(entregadas)],
  ]);
}

function datosMovimiento(doc: Documento, salida: MovimientoSalida, y: number): number {
  const filas: [string, string][] = [
    ['Tipo de salida', TIPO_SALIDA_TEXTO[salida.tipo]],
    ['Medicamento', `${salida.clave} · ${salida.nombreGenerico}`],
  ];
  if (salida.institucion) filas.push(['Institución', salida.institucion]);
  filas.push(['Registró (Almacén)', salida.usuario || 'Sin dato'], ['Fecha y hora', fechaHora(salida.fecha)]);
  return bloqueDatos(doc, 'Datos del movimiento', y, filas);
}

export function bloqueDatos(doc: Documento, titulo: string, y: number, filas: [string, string][]): number {
  subtitulo(doc, titulo, y);
  anotar(doc, { tipo: 'datos', filas });
  autoTable(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    body: filas,
    theme: 'plain',
    styles: { fontSize: 10, cellPadding: { top: 1.8, bottom: 1.8, left: 2, right: 2 }, textColor: [43, 43, 43] },
    columnStyles: { 0: { cellWidth: 58, textColor: GRIS }, 1: { fontStyle: 'bold' } },
  });
  return doc.lastAutoTable.finalY + 8;
}

/** Texto de recibido: deja por escrito de quién se recibió la solicitud y cuándo. */
function leyenda(doc: Documento, grupo: MovimientoSalida[], y: number, logo?: string): number {
  const primera = grupo[0];
  const ultima = grupo[grupo.length - 1];
  const cajas = grupo.reduce((total, salida) => total + salida.cajas, 0);
  let texto: string;
  if (primera.pedidoId != null) {
    const quien = primera.solicitadoPor ? `de ${primera.solicitadoPor}, del área de Farmacia,` : 'del área de Farmacia';
    const cuando = primera.fechaSolicitud ? ` el día ${fechaLarga(primera.fechaSolicitud)}` : '';
    const claves = new Set(grupo.map((s) => s.clave)).size;
    texto =
      `Recibí el pedido ${folioPedido(primera.pedidoId)} ${quien}${cuando}, ` +
      `y lo atendí entregando ${cajas} caja(s) de ${claves} clave(s), de los lotes y ubicaciones que se detallan en este comprobante.`;
  } else if (primera.solicitudId != null) {
    const quien = primera.solicitadoPor ? `de ${primera.solicitadoPor}, del área de Farmacia,` : 'del área de Farmacia';
    const cuando = primera.fechaSolicitud ? ` el día ${fechaLarga(primera.fechaSolicitud)}` : '';
    texto =
      `Recibí la solicitud ${primera.folio} ${quien}${cuando}, ` +
      `por ${primera.cantidadSolicitada ?? cajas} caja(s) de ${primera.clave} · ${primera.nombreGenerico}, ` +
      `y la atendí entregando ${cajas} caja(s) de los lotes y ubicaciones que se detallan en este comprobante.`;
  } else {
    const destino = primera.institucion ? ` a ${primera.institucion}` : '';
    texto =
      `Se registró la salida de ${cajas} caja(s) de ${primera.clave} · ${primera.nombreGenerico}${destino} ` +
      `el día ${fechaLarga(ultima.fecha)}, del lote y ubicación que se detallan en este comprobante.`;
  }
  const ancho = doc.internal.pageSize.getWidth() - MARGEN * 2;
  doc.setFont('helvetica', 'normal');
  doc.setFontSize(10);
  const lineas = doc.splitTextToSize(texto, ancho - 10) as string[];
  const alto = lineas.length * 5.2 + 8;
  y = asegurarEspacio(doc, y, alto, primera, logo);

  doc.setFillColor(248, 245, 240);
  doc.rect(MARGEN, y, ancho, alto, 'F');
  doc.setFillColor(...DORADO);
  doc.rect(MARGEN, y, 1.2, alto, 'F');
  doc.setTextColor(43, 43, 43);
  doc.text(lineas, MARGEN + 5, y + 6.5, { lineHeightFactor: 1.5 });
  anotar(doc, { tipo: 'texto', texto });
  return y + alto + 8;
}

function tablaEntregas(doc: Documento, grupo: MovimientoSalida[], y: number): number {
  const esSolicitud = grupo[0].solicitudId != null;
  subtitulo(doc, esSolicitud ? 'Entregas de Almacén' : 'Detalle de la salida', y);
  const total = grupo.reduce((suma, salida) => suma + salida.cajas, 0);
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Fecha y hora', 'Lote', 'Caducidad', 'Ubicación', 'Cajas', esSolicitud ? 'Despachó (Almacén)' : 'Registró']],
    body: grupo.map((salida) => [fechaHora(salida.fecha), salida.lote, formatoCaducidad(salida.caducidad), salida.ubicacion, String(salida.cajas), salida.usuario || 'Sin dato']),
    foot: grupo.length > 1 ? [['', '', '', 'Total', { content: String(total), styles: { halign: 'right' } }, '']] : undefined,
    theme: 'grid',
    styles: { fontSize: 9, cellPadding: 2.2, lineColor: [228, 221, 211], lineWidth: 0.2, textColor: [43, 43, 43] },
    headStyles: { fillColor: GUINDA, textColor: 255, fontStyle: 'bold' },
    footStyles: { fillColor: [246, 233, 237], textColor: GUINDA, fontStyle: 'bold' },
    alternateRowStyles: { fillColor: [250, 248, 245] },
    columnStyles: { 4: { halign: 'right' } },
  });
  return doc.lastAutoTable.finalY + 10;
}

function firmas(doc: Documento, grupo: MovimientoSalida[], y: number, logo?: string, titulo?: string): void {
  const salida = grupo[0];
  // Por Almacén firma quien hizo la última entrega.
  const almacen = grupo[grupo.length - 1].usuario;
  // El comprobante se queda en Almacén: firman quien despachó y el jefe en turno, y lleva el sello de Almacén.
  const comprobante = !titulo;
  y = asegurarEspacio(doc, y, comprobante ? 62 : 34, salida, logo, titulo);
  const alto = doc.internal.pageSize.getHeight();
  const ancho = doc.internal.pageSize.getWidth();
  const recibe: [string, string] = salida.solicitudId != null
    ? ['Recibió · Farmacia', salida.solicitadoPor ?? '']
    : [salida.institucion ? `Recibió · ${salida.institucion}` : 'Autorizó', ''];
  const firmantes: [string, string][] = comprobante
    ? [['Despachó · Almacén', almacen], ['Jefe en turno · Almacén', ''], recibe]
    : [['Entregó · Almacén', almacen], recibe];
  const separacion = comprobante ? 10 : 20;
  const columna = (ancho - MARGEN * 2 - separacion * (firmantes.length - 1)) / firmantes.length;
  // Las firmas van hacia el pie de la hoja si hay lugar (dejando el sello debajo); si no, debajo de lo anterior.
  const lineaY = Math.max(y + 22, Math.min(alto - (comprobante ? 72 : 44), y + 60));
  doc.setDrawColor(...GRIS);
  doc.setLineWidth(0.3);
  anotar(doc, { tipo: 'firmas', firmantes });
  firmantes.forEach(([cargo, nombre], i) => {
    const centro = MARGEN + i * (columna + separacion) + columna / 2;
    doc.line(centro - columna / 2, lineaY, centro + columna / 2, lineaY);
    doc.setTextColor(43, 43, 43);
    doc.setFont('helvetica', 'bold');
    doc.setFontSize(9.5);
    doc.text(nombre || 'Nombre', centro, lineaY + 5, { align: 'center', maxWidth: columna });
    doc.setTextColor(...GRIS);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(8.5);
    doc.text(`${cargo} · firma`, centro, lineaY + 9.5, { align: 'center', maxWidth: columna });
  });
  if (comprobante) {
    // Recuadro para el sello de Almacén.
    const selloY = lineaY + 16;
    doc.setDrawColor(...GRIS);
    doc.setLineDashPattern([1.5, 1.5], 0);
    doc.roundedRect(ancho / 2 - 30, selloY, 60, 24, 2, 2);
    doc.setLineDashPattern([], 0);
    doc.setTextColor(...GRIS);
    doc.setFontSize(8.5);
    doc.text('Sello de Almacén', ancho / 2, selloY + 27.5, { align: 'center' });
    anotar(doc, { tipo: 'texto', texto: 'Sello de Almacén:' });
  }
}

export function pies(doc: Documento, generado: Date, generadoPor: string): void {
  anotar(doc, { tipo: 'pie', texto: `Generado el ${fechaHora(generado)} por ${generadoPor || 'usuario del sistema'}.` });
  const paginas = doc.getNumberOfPages();
  const ancho = doc.internal.pageSize.getWidth();
  const alto = doc.internal.pageSize.getHeight();
  for (let pagina = 1; pagina <= paginas; pagina++) {
    doc.setPage(pagina);
    doc.setDrawColor(228, 221, 211);
    doc.line(MARGEN, alto - 14, ancho - MARGEN, alto - 14);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(8);
    doc.setTextColor(...GRIS);
    doc.text(`Generado el ${fechaHora(generado)} por ${generadoPor || 'usuario del sistema'}.`, MARGEN, alto - 9);
    doc.text(`Página ${pagina} de ${paginas}`, ancho - MARGEN, alto - 9, { align: 'right' });
  }
}

export function subtitulo(doc: Documento, texto: string, y: number): void {
  anotar(doc, { tipo: 'subtitulo', texto });
  doc.setFont('helvetica', 'bold');
  doc.setFontSize(11);
  doc.setTextColor(...GUINDA);
  doc.text(texto.toUpperCase(), MARGEN, y);
}

// Folio de la solicitud; los movimientos sin solicitud se identifican por su número.
function referencia(salida: MovimientoSalida): string {
  if (salida.pedidoId != null) return folioPedido(salida.pedidoId);
  return salida.solicitudId != null ? salida.folio : `MOV-${String(salida.id).padStart(5, '0')}`;
}

function ordenarPorFecha(salidas: MovimientoSalida[]): MovimientoSalida[] {
  return [...salidas].sort((a, b) => a.fecha.localeCompare(b.fecha));
}

// "6 de octubre de 2026 a las 10:43 h"
function fechaLarga(fecha: string): string {
  const valor = new Date(fecha);
  const dia = valor.toLocaleDateString('es-MX', { day: 'numeric', month: 'long', year: 'numeric' });
  const hora = valor.toLocaleTimeString('es-MX', { hour: '2-digit', minute: '2-digit', hour12: false });
  return `${dia} a las ${hora} h`;
}

function fechaHora(fecha: string | Date): string {
  const valor = typeof fecha === 'string' ? new Date(fecha) : fecha;
  return valor.toLocaleString('es-MX', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false });
}

function nombreArchivo(grupos: MovimientoSalida[][], generado: Date): string {
  const dia = generado.toLocaleDateString('en-CA');
  if (grupos.length === 1) return `salida-${referencia(grupos[0][0]).replace(/[^\w-]+/g, '-')}-${dia}.pdf`;
  return `salidas-${grupos.length}-${dia}.pdf`;
}
