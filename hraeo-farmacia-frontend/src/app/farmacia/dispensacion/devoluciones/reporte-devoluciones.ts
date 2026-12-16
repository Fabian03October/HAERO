import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';
import {
  Documento, ESTILO_TABLA, GRIS, MARGEN, encabezadoBase, pies, tabla,
} from '../../../almacen/despacho/salidas-registradas/comprobante-salidas';
import { DevolucionAgrupada, comoSeComprobo, fechaHora } from './agrupar-devoluciones';

const PIE_TABLA = { fillColor: [246, 233, 237] as [number, number, number], textColor: [97, 18, 50] as [number, number, number], fontStyle: 'bold' as const };

function queQuedo(g: DevolucionAgrupada): string {
  return g.estadoReceta === 'CANCELADA' ? 'Cerrada: ya no se surte' : 'Se puede volver a surtir';
}

function enResumen(g: DevolucionAgrupada): string {
  return g.enResumen === 'DEVOLUCION'
    ? `"Devolucion Farmacia" en el resumen del ${fechaHora(g.diaResumen)}`
    : `Se restó en el resumen del ${fechaHora(g.diaResumen)}`;
}

/**
 * Datos en dos columnas (etiqueta, valor, etiqueta, valor) para que el comprobante quepa compacto.
 * Ancho útil de la hoja carta vertical: 216 - 2 × 16 = 184 mm.
 */
function datosCompactos(doc: Documento, y: number, filas: [string, string][]): number {
  const body: string[][] = [];
  for (let i = 0; i < filas.length; i += 2) {
    body.push([filas[i][0], filas[i][1], filas[i + 1]?.[0] ?? '', filas[i + 1]?.[1] ?? '']);
  }
  autoTable(doc, {
    startY: y,
    margin: { left: MARGEN, right: MARGEN },
    body,
    theme: 'plain',
    styles: { fontSize: 8, cellPadding: { top: 1, bottom: 1, left: 1.5, right: 1.5 }, textColor: [43, 43, 43], overflow: 'linebreak', valign: 'top' },
    columnStyles: {
      0: { cellWidth: 24, textColor: GRIS }, 1: { cellWidth: 68, fontStyle: 'bold' },
      2: { cellWidth: 24, textColor: GRIS }, 3: { cellWidth: 68, fontStyle: 'bold' },
    },
  });
  return doc.lastAutoTable.finalY + 5;
}

/** Comprobante de una devolución, en una hoja: quién devolvió, de qué entrega, quién la registró y cada lote. */
export function armarComprobanteDevolucion(g: DevolucionAgrupada, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  let y = encabezadoBase(doc, 'Devolución a Farmacia', `Entrega ${g.folioEntrega}`, 'Farmacia', logo) - 4;
  y = datosCompactos(doc, y, [
    ['Paciente', g.paciente], ['Expediente', g.expediente ?? '—'],
    ['Devolución', fechaHora(g.fecha)], ['Registró', g.registro ?? '—'],
    ['Entrega', `${g.folioEntrega} · ${fechaHora(g.fechaEntrega)}`], ['Entregó', g.entrego ?? '—'],
    ['Receta', `${g.receta ?? '—'} · ${queQuedo(g)}`], ['Intelisis', enResumen(g)],
    ['Motivo', g.motivo ?? 'Sin motivo'], ['Piezas', `${g.piezas}${g.danadas ? ` (${g.danadas} dañadas: merma)` : ''}`],
  ]);
  tabla(doc, {
    startY: y,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Clave', 'Medicamento', 'Lote', 'Caducidad', 'Pz', 'Estado', 'Comprobado']],
    body: g.partidas.map((p) => [
      p.clave, p.medicamento ?? '—', p.lote, p.caducidad ? fechaHora(p.caducidad) : '—', String(p.piezas),
      p.danado ? 'Dañado: merma' : 'Regresó al lote', comoSeComprobo(p.verificacion),
    ]),
    foot: [['', '', '', 'Total', { content: String(g.piezas), styles: { halign: 'right' } }, '', '']],
    ...ESTILO_TABLA,
    styles: { ...ESTILO_TABLA.styles, fontSize: 7.5, cellPadding: 1.4, overflow: 'linebreak' },
    footStyles: PIE_TABLA,
    // 24 + 62 + 26 + 18 + 10 + 22 + 22 = 184 mm: cabe justo en la hoja.
    columnStyles: {
      0: { cellWidth: 24 }, 1: { cellWidth: 62 }, 2: { cellWidth: 26 }, 3: { cellWidth: 18 },
      4: { cellWidth: 10, halign: 'right' }, 5: { cellWidth: 22 }, 6: { cellWidth: 22 },
    },
  });
  pies(doc, new Date(), generadoPor);
  return doc;
}

/** Reporte de las devoluciones de un periodo: un renglón por lote devuelto. */
export function armarReporteDevoluciones(grupos: DevolucionAgrupada[], periodo: string, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter', orientation: 'landscape' }) as Documento;
  let y = encabezadoBase(doc, 'Devoluciones a Farmacia', periodo, 'Farmacia', logo) - 4;
  const piezas = grupos.reduce((t, g) => t + g.piezas, 0);
  const danadas = grupos.reduce((t, g) => t + g.danadas, 0);
  y = datosCompactos(doc, y, [
    ['Periodo', periodo], ['Devoluciones', String(grupos.length)],
    ['Piezas devueltas', piezas.toLocaleString('es-MX')], ['Dañadas (merma)', danadas.toLocaleString('es-MX')],
  ]);
  const body = grupos.flatMap((g) => g.partidas.map((p) => [
    fechaHora(g.fecha), g.folioEntrega, g.receta ?? '—', g.paciente + (g.expediente ? ` (exp. ${g.expediente})` : ''),
    p.clave, p.medicamento ?? '—', p.lote, String(p.piezas), p.danado ? 'Dañado' : 'Buen estado', g.motivo ?? 'Sin motivo', g.registro ?? '—',
  ]));
  tabla(doc, {
    startY: y,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Fecha', 'Entrega', 'Receta', 'Paciente', 'Clave', 'Medicamento', 'Lote', 'Pz', 'Estado', 'Motivo', 'Registró']],
    body: body.length ? body : [[{ content: 'No hay devoluciones en este periodo.', colSpan: 11 }]],
    foot: [['', '', '', '', '', '', 'Total', { content: String(piezas), styles: { halign: 'right' } }, '', '', '']],
    ...ESTILO_TABLA,
    styles: { ...ESTILO_TABLA.styles, fontSize: 7, cellPadding: 1.2, overflow: 'linebreak' },
    footStyles: PIE_TABLA,
    // Suman 247 mm, el ancho útil de la hoja carta horizontal (279 - 2 × 16).
    columnStyles: {
      0: { cellWidth: 20 }, 1: { cellWidth: 16 }, 2: { cellWidth: 16 }, 3: { cellWidth: 34 }, 4: { cellWidth: 22 },
      5: { cellWidth: 44 }, 6: { cellWidth: 22 }, 7: { cellWidth: 10, halign: 'right' }, 8: { cellWidth: 16 },
      9: { cellWidth: 28 }, 10: { cellWidth: 19 },
    },
  });
  pies(doc, new Date(), generadoPor);
  return doc;
}
