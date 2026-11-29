import { jsPDF } from 'jspdf';
import { anotar } from '../../../shared/reporte-excel';
import { Baja } from '../../farmacia-api';
import {
  DORADO, Documento, ESTILO_TABLA, GRIS, MARGEN, bloqueDatos, encabezadoBase, pies, subtitulo, tabla,
} from '../../../almacen/despacho/salidas-registradas/comprobante-salidas';

const MOTIVO: Record<string, string> = { CADUCIDAD: 'Caducidad', DANO: 'Daño', EXTRAVIO: 'Extravío' };

function dia(valor: string): string {
  const [a, m, d] = valor.slice(0, 10).split('-');
  return `${d}/${m}/${a}`;
}

/**
 * Reporte de bajas de Farmacia (caducados, daños y extravíos) de un periodo: qué se entrega, de qué lote y estante,
 * cuántas piezas, y las firmas de quien entrega, el jefe en turno y quien recibe, con el sello.
 */
export function armarReporteBajas(bajas: Baja[], titulo: string, periodo: string, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  let y = encabezadoBase(doc, titulo, periodo, 'Farmacia', logo);
  const piezas = bajas.reduce((t, b) => t + b.piezas, 0);
  y = bloqueDatos(doc, 'Resumen', y, [
    ['Periodo', periodo],
    ['Lotes', String(bajas.length)],
    ['Piezas', piezas.toLocaleString('es-MX')],
  ]);
  subtitulo(doc, 'Medicamento que se entrega', y);
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Fecha', 'Clave', 'Medicamento', 'Lote', 'Caducidad', 'Estante', 'Piezas', 'Motivo']],
    body: bajas.length
      ? bajas.map((b) => [dia(b.fecha), b.clave, b.medicamento.length > 50 ? b.medicamento.slice(0, 48) + '…' : b.medicamento,
        b.lote, dia(b.caducidad), b.ubicacion ?? '—', String(b.piezas), MOTIVO[b.motivo] + (b.detalle && b.motivo !== 'CADUCIDAD' ? `: ${b.detalle}` : '')])
      : [[{ content: 'No hay bajas en este periodo.', colSpan: 8 }]],
    foot: [['', '', '', '', '', 'Total', { content: String(piezas), styles: { halign: 'right' } }, '']],
    ...ESTILO_TABLA,
    footStyles: { fillColor: [246, 233, 237], textColor: [97, 18, 50], fontStyle: 'bold' },
    columnStyles: { 2: { cellWidth: 48 }, 6: { halign: 'right' } },
  });
  y = doc.lastAutoTable.finalY + 12;

  // Firmas y sello.
  const alto = doc.internal.pageSize.getHeight();
  const ancho = doc.internal.pageSize.getWidth();
  if (y + 62 > alto - 20) {
    doc.addPage();
    y = encabezadoBase(doc, titulo, periodo, 'Farmacia', logo);
  }
  const firmantes: [string, string][] = [['Entregó · Farmacia', ''], ['Jefe en turno', ''], ['Recibió', '']];
  anotar(doc, { tipo: 'firmas', firmantes });
  const columna = (ancho - MARGEN * 2 - 20) / 3;
  const lineaY = Math.max(y + 18, Math.min(alto - 72, y + 40));
  doc.setDrawColor(...GRIS);
  doc.setLineWidth(0.3);
  firmantes.forEach(([cargo], i) => {
    const centro = MARGEN + i * (columna + 10) + columna / 2;
    doc.line(centro - columna / 2, lineaY, centro + columna / 2, lineaY);
    doc.setTextColor(...GRIS);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(8.5);
    doc.text(`Nombre y firma · ${cargo}`, centro, lineaY + 5, { align: 'center', maxWidth: columna });
  });
  doc.setDrawColor(...DORADO);
  doc.setLineDashPattern([1.5, 1.5], 0);
  doc.roundedRect(ancho / 2 - 30, lineaY + 12, 60, 24, 2, 2);
  doc.setLineDashPattern([], 0);
  doc.text('Sello', ancho / 2, lineaY + 39.5, { align: 'center' });
  pies(doc, new Date(), generadoPor);
  return doc;
}
