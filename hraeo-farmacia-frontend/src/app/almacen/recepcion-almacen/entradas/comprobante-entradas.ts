import { jsPDF } from 'jspdf';
import { EntradaRegistrada } from '../../almacen-api';
import { formatoCaducidad } from '../../solicitudes-almacen';
import {
  Documento, ESTILO_TABLA, GRIS, MARGEN, bloqueDatos, encabezadoBase, pies, subtitulo, tabla,
} from '../../despacho/salidas-registradas/comprobante-salidas';

const fecha = (valor: string | null) => (valor ? formatoCaducidad(valor.slice(0, 10)) : '—');
const fechaHora = (valor: string) => `${formatoCaducidad(valor.slice(0, 10))} ${valor.slice(11, 16)}`;
const redFria = (valor: boolean | null) => (valor == null ? '—' : valor ? 'Sí' : 'No');

/** Comprobante de una entrada: qué llegó, de qué pedido y orden de suministro, dónde quedó y quién lo recibió. */
export function armarComprobanteEntrada(e: EntradaRegistrada, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  let y = encabezadoBase(doc, 'Comprobante de entrada a Almacén', `Entrada ${e.id}`, fechaHora(e.fecha_alta), logo);
  y = bloqueDatos(doc, 'Pedido', y, [
    ['Proveedor', e.proveedor ?? '—'],
    ['Pedido', e.numero_pedido ?? 'Sin pedido (donación o traspaso)'],
    ['Contrato', e.contrato ?? '—'],
    ['Orden de suministro', e.orden_suministro ?? '—'],
    ['Movimiento en Intelisis', e.movimiento_intelisis ?? '—'],
    ['Llegó', fecha(e.fecha_llegada)],
    ['Capturado', fechaHora(e.fecha_alta)],
  ]);
  y = bloqueDatos(doc, 'Medicamento', y, [
    ['Clave', e.medicamento_clave],
    ['Medicamento', `${e.nombre_generico}${e.presentacion ? ' · ' + e.presentacion : ''}`],
    ['Lote', e.numero_lote],
    ['Caducidad', fecha(e.caducidad)],
    ['Cajas recibidas', `${e.cajas_confirmadas ?? 0}${e.cajas_intelisis != null ? ` (Intelisis: ${Number(e.cajas_intelisis)})` : ''}`],
    ['Ubicación', e.ubicaciones ?? '—'],
    ['Fondo', e.fondo ?? '—'],
    ['Carta canje', e.carta_canje ?? '—'],
    ['Red fría', redFria(e.red_fria)],
    ['Observaciones', e.observaciones ?? '—'],
  ]);
  firmas(doc, y, [['Recibió · Almacén', e.usuario ?? ''], ['Entregó · Proveedor', e.entregado_por ?? '']]);
  pies(doc, new Date(), generadoPor);
  return doc;
}

function firmas(doc: Documento, y: number, firmantes: [string, string][]): void {
  const ancho = doc.internal.pageSize.getWidth();
  const alto = doc.internal.pageSize.getHeight();
  if (y + 30 > alto - 20) {
    doc.addPage();
    y = 30;
  }
  const lineaY = Math.max(y + 20, Math.min(alto - 40, y + 50));
  const columna = (ancho - MARGEN * 2 - 20) / 2;
  doc.setDrawColor(...GRIS);
  firmantes.forEach(([cargo, nombre], i) => {
    const centro = MARGEN + i * (columna + 20) + columna / 2;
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
}

/** Reporte de entradas del periodo, una tabla por pedido (proveedor, contrato y lo que llegó). */
export function armarReporteEntradas(entradas: EntradaRegistrada[], desde: string, hasta: string, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter', orientation: 'landscape' }) as Documento;
  const periodo = desde === hasta ? formatoCaducidad(desde) : `${formatoCaducidad(desde)} al ${formatoCaducidad(hasta)}`;
  let y = encabezadoBase(doc, 'Reporte de entradas a Almacén', periodo, `${entradas.length} entradas`, logo);
  const porPedido = new Map<string, EntradaRegistrada[]>();
  for (const e of entradas) {
    const llave = e.numero_pedido ?? 'Sin pedido';
    porPedido.set(llave, [...(porPedido.get(llave) ?? []), e]);
  }
  for (const [pedido, filas] of porPedido) {
    if (y > doc.internal.pageSize.getHeight() - 45) {
      doc.addPage();
      y = 20;
    }
    const primera = filas[0];
    subtitulo(doc, `${pedido} · ${primera.proveedor ?? 'sin proveedor'}${primera.contrato ? ' · contrato ' + primera.contrato : ''}`, y);
    tabla(doc, {
      ...ESTILO_TABLA,
      startY: y + 3,
      margin: { left: MARGEN, right: MARGEN, top: 20, bottom: 20 },
      head: [['Capturado', 'Llegó', 'Clave', 'Medicamento', 'Lote', 'Caducidad', 'Cajas', 'Orden de suministro', 'Fondo', 'Carta canje', 'Red fría', 'Recibió']],
      body: filas.map((e) => [fechaHora(e.fecha_alta), fecha(e.fecha_llegada), e.medicamento_clave, e.nombre_generico, e.numero_lote, fecha(e.caducidad),
        String(e.cajas_confirmadas ?? 0), e.orden_suministro ?? '—', e.fondo ?? '—', e.carta_canje ?? '—', redFria(e.red_fria), e.usuario ?? '—']),
      foot: [['', '', '', '', '', 'Total', String(filas.reduce((t, e) => t + (e.cajas_confirmadas ?? 0), 0)), '', '', '', '', '']],
      footStyles: { fillColor: [250, 248, 245], textColor: [43, 43, 43], fontStyle: 'bold' },
      columnStyles: { 3: { cellWidth: 52 } },
    });
    y = doc.lastAutoTable.finalY + 10;
  }
  pies(doc, new Date(), generadoPor);
  return doc;
}
