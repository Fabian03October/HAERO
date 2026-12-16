import { jsPDF } from 'jspdf';
import { anotar } from '../reporte-excel';
import {
  DORADO, Documento, ESTILO_TABLA, GRIS, GUINDA, MARGEN, bloqueDatos, encabezadoBase, pies, subtitulo, tabla,
} from '../../almacen/despacho/salidas-registradas/comprobante-salidas';

// Acta de entrega de caducados y dañados de Farmacia a Almacén (la crea Farmacia, la recibe Almacén).
export interface PartidaActa {
  id: number;
  bajaId: number;
  clave: string;
  medicamento: string;
  lote: string;
  caducidad: string;
  ubicacion: string | null;
  motivo: 'CADUCIDAD' | 'DANO';
  piezasEnviadas: number;
  piezasRecibidas: number | null;
  motivoDiferencia: string | null;
}

export interface ActaCaducos {
  id: number;
  folio: string;
  fecha: string;
  entrego: string;
  observaciones: string | null;
  estatus: 'ENVIADA' | 'RECIBIDA' | 'DESHECHA';
  recibio: string | null;
  fechaRecepcion: string | null;
  partidas: PartidaActa[];
  // Si se deshizo (se armó mal): quién, cuándo y por qué. Sus bajas volvieron a pendientes.
  deshizo: string | null;
  fechaDeshecha: string | null;
  motivoDeshacer: string | null;
}

export interface PendienteActa {
  bajaId: number;
  clave: string;
  medicamento: string;
  lote: string;
  caducidad: string;
  ubicacion: string | null;
  piezas: number;
  motivo: 'CADUCIDAD' | 'DANO';
  detalle: string | null;
  fecha: string;
}

export const MOTIVO_ACTA: Record<string, string> = { CADUCIDAD: 'Caducidad', DANO: 'Daño' };

/** Días desde que se envió el acta (para la alerta de "sin recibir"). */
export function diasSinRecibir(acta: ActaCaducos): number {
  // Unos segundos de diferencia entre el reloj del servidor y el de la computadora no deben dar "-1 día".
  return Math.max(0, Math.floor((Date.now() - new Date(acta.fecha).getTime()) / 86_400_000));
}

function fechaHora(valor: string): string {
  return new Date(valor).toLocaleString('es-MX', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false });
}

function dia(valor: string): string {
  const [a, m, d] = valor.slice(0, 10).split('-');
  return `${d}/${m}/${a}`;
}

/** El acta en PDF: lo entregado lote por lote, lo recibido (si ya se recibió) y las firmas con el sello. */
export function armarActa(acta: ActaCaducos, generadoPor: string, logo?: string): Documento {
  const doc = new jsPDF({ unit: 'mm', format: 'letter' }) as Documento;
  const titulo = 'Acta de entrega de caducados y dañados';
  let y = encabezadoBase(doc, titulo, acta.folio, 'Farmacia → Almacén', logo);
  const enviadas = acta.partidas.reduce((t, p) => t + p.piezasEnviadas, 0);
  const recibida = acta.estatus === 'RECIBIDA';
  const recibidas = acta.partidas.reduce((t, p) => t + (p.piezasRecibidas ?? 0), 0);
  y = bloqueDatos(doc, 'Datos del acta', y, [
    ['Entregó (Farmacia)', acta.entrego],
    ['Fecha y hora de entrega', fechaHora(acta.fecha)],
    ['Lotes · piezas entregadas', `${acta.partidas.length} · ${enviadas}`],
    ['Recepción en Almacén', recibida ? `${acta.recibio} · ${fechaHora(acta.fechaRecepcion!)} · ${recibidas} piezas recibidas`
      : acta.estatus === 'DESHECHA' ? `DESHECHA por ${acta.deshizo} · ${fechaHora(acta.fechaDeshecha!)} · ${acta.motivoDeshacer}` : 'Pendiente de recibir'],
    ...(acta.observaciones ? [['Observaciones', acta.observaciones] as [string, string]] : []),
  ]);
  subtitulo(doc, 'Medicamento entregado', y);
  tabla(doc, {
    startY: y + 3,
    margin: { left: MARGEN, right: MARGEN },
    head: [['Clave', 'Medicamento', 'Lote', 'Caducidad', 'Estante', 'Motivo', 'Enviadas', 'Recibidas']],
    body: acta.partidas.map((p) => [p.clave, p.medicamento.length > 46 ? p.medicamento.slice(0, 44) + '…' : p.medicamento, p.lote,
      dia(p.caducidad), p.ubicacion ?? '—', MOTIVO_ACTA[p.motivo] ?? p.motivo, String(p.piezasEnviadas),
      p.piezasRecibidas == null ? '' : String(p.piezasRecibidas) + (p.motivoDiferencia ? ` (${p.motivoDiferencia})` : '')]),
    foot: [['', '', '', '', '', 'Total', { content: String(enviadas), styles: { halign: 'right' } }, recibida ? String(recibidas) : '']],
    ...ESTILO_TABLA,
    footStyles: { fillColor: [246, 233, 237], textColor: GUINDA, fontStyle: 'bold' },
    columnStyles: { 1: { cellWidth: 44 }, 6: { halign: 'right' } },
  });
  y = doc.lastAutoTable.finalY + 12;

  const alto = doc.internal.pageSize.getHeight();
  const ancho = doc.internal.pageSize.getWidth();
  if (y + 62 > alto - 20) {
    doc.addPage();
    y = encabezadoBase(doc, titulo, acta.folio, 'Farmacia → Almacén', logo);
  }
  const firmantes: [string, string][] = [['Entregó · Farmacia', acta.entrego], ['Jefe en turno', ''], ['Recibió · Almacén', acta.recibio ?? '']];
  anotar(doc, { tipo: 'firmas', firmantes });
  const columna = (ancho - MARGEN * 2 - 20) / 3;
  const lineaY = Math.max(y + 18, Math.min(alto - 72, y + 40));
  doc.setDrawColor(...GRIS);
  doc.setLineWidth(0.3);
  firmantes.forEach(([cargo, nombre], i) => {
    const centro = MARGEN + i * (columna + 10) + columna / 2;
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
  doc.setDrawColor(...DORADO);
  doc.setLineDashPattern([1.5, 1.5], 0);
  doc.roundedRect(ancho / 2 - 30, lineaY + 15, 60, 24, 2, 2);
  doc.setLineDashPattern([], 0);
  doc.text('Sello de Almacén', ancho / 2, lineaY + 42.5, { align: 'center' });
  pies(doc, new Date(), generadoPor);
  return doc;
}

/** Abre el acta en una pestaña ya abierta en el clic (o en una nueva; si el navegador la bloquea, la descarga). */
export async function mostrarActa(acta: ActaCaducos, generadoPor: string, pestana: Window | null = null): Promise<void> {
  const { cargarLogo, imprimirPdf } = await import('../../almacen/despacho/salidas-registradas/comprobante-salidas');
  imprimirPdf(armarActa(acta, generadoPor, await cargarLogo()), pestana, `acta-${acta.folio}.pdf`);
}
