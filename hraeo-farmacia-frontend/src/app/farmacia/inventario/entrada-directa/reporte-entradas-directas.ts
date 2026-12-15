import { jsPDF } from 'jspdf';
import { EntradaDirectaRenglon } from '../../farmacia-api';
import {
  Documento, ESTILO_TABLA, MARGEN, bloqueDatos, encabezadoBase, pies, subtitulo, tabla,
} from '../../../almacen/despacho/salidas-registradas/comprobante-salidas';

import { cajasDe } from './cajas';

function dia(valor: string): string {
  const [a, m, d] = valor.slice(0, 10).split('-');
  return `${d}/${m}/${a}`;
}

/**
 * Reporte de entradas directas a Farmacia de un periodo: quién las registró, qué medicamento, lote, piezas y su
 * equivalente en cajas. Sale igual en PDF y en Excel.
 */
export function armarReporteEntradasDirectas(
  renglones: EntradaDirectaRenglon[], quien: string, periodo: string, generadoPor: string, logo?: string,
): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter', orientation: 'landscape' }) as Documento;
  const titulo = 'Entradas directas a Farmacia';
  let y = encabezadoBase(doc, titulo, periodo, 'Farmacia', logo);
  const piezas = renglones.reduce((t, r) => t + r.piezas, 0);
  y = bloqueDatos(doc, 'Resumen', y, [
    ['Periodo', periodo],
    ['Registró', quien],
    ['Entradas', String(new Set(renglones.map((r) => r.entrada)).size)],
    ['Lotes', String(renglones.length)],
    ['Piezas', piezas.toLocaleString('es-MX')],
  ]);
  subtitulo(doc, 'Medicamento que entró', y);
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Entrada', 'Fecha', 'Quién', 'Clave', 'Medicamento', 'Lote', 'Caducidad', 'Piezas', 'Pzs por caja', 'Cajas', 'Motivo']],
    body: renglones.length
      ? renglones.map((r) => [
        `E-${r.entrada}`, `${dia(r.fecha)} ${r.fecha.slice(11, 16)}`, r.usuario, r.clave, r.nombre, r.lote, dia(r.caducidad),
        String(r.piezas), r.piezasPorCaja && r.piezasPorCaja > 1 ? String(r.piezasPorCaja) : '—', cajasDe(r.piezas, r.piezasPorCaja),
        r.motivo ?? '—',
      ])
      : [[{ content: 'No hay entradas directas en este periodo.', colSpan: 11 }]],
    foot: [['', '', '', '', '', '', 'Total', { content: String(piezas), styles: { halign: 'right' } }, '', '', '']],
    ...ESTILO_TABLA,
    styles: { ...ESTILO_TABLA.styles, fontSize: 7.5 },
    footStyles: { fillColor: [246, 233, 237], textColor: [97, 18, 50], fontStyle: 'bold' },
    columnStyles: {
      0: { cellWidth: 15 }, 1: { cellWidth: 22 }, 2: { cellWidth: 28 }, 3: { cellWidth: 24 }, 4: { cellWidth: 62 },
      7: { halign: 'right' }, 8: { halign: 'right' }, 9: { halign: 'right' },
    },
  });
  pies(doc, new Date(), generadoPor);
  return doc;
}
