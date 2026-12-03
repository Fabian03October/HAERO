import { firstValueFrom } from 'rxjs';
import type { AreaConteo, FarmaciaApi } from '../../farmacia-api';
// Reporte "Inventario" del conteo inicial (formato acordado): datos generales, resumen por fuente de financiamiento,
// detalle por estante y una firma por cada persona que contó más la del responsable.
export interface RenglonInventario {
  estante: string | null;
  clave: string;
  descripcion: string;
  lote: string;
  caducidad: string;
  cantidad: number;
  contadoPor: string;
  fuente: string;
  precio: number | null;
  importe: number | null;
}
export interface ReporteInventario {
  area: string;
  generado: string;
  cerrado: boolean;
  contaron: string[];
  renglones: RenglonInventario[];
}


/** Pide el reporte al servidor, arma el PDF y lo descarga. */
export async function descargarReporteInventario(api: FarmaciaApi, area: AreaConteo): Promise<void> {
  const pdf = await armarReporteInventario(await firstValueFrom(api.reporteInventario(area)));
  const url = URL.createObjectURL(pdf);
  const enlace = document.createElement('a');
  enlace.href = url;
  enlace.download = `Inventario ${area === 'almacen' ? 'Almacen' : 'Farmacia'}.pdf`;
  enlace.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

const FUENTES = ['Compra del hospital', 'FONSABI · SADMI', 'FONSABI · SAEAC', 'FONSABI · SFAS', 'FONSABI · SAEPGC', 'Traspaso IMSS', 'Otra donación'];
const pesos = (n: number | null) => (n == null ? '—' : n.toLocaleString('es-MX', { style: 'currency', currency: 'MXN' }));
const fecha = (iso: string) => iso.slice(0, 10).split('-').reverse().join('/');

export async function armarReporteInventario(r: ReporteInventario): Promise<Blob> {
  const { jsPDF } = await import('jspdf');
  const autoTable = (await import('jspdf-autotable')).default;
  const doc = new jsPDF({ unit: 'mm', format: 'letter' });
  const ancho = 215.9;
  const area = r.area === 'ALMACEN' ? 'ALMACÉN' : 'FARMACIA';
  const unidad = r.area === 'ALMACEN' ? 'Cajas' : 'Piezas';
  const encabezado = () => {
    doc.setFont('helvetica', 'bold');
    doc.setFontSize(10);
    doc.text('SERVICIOS DE SALUD DEL INSTITUTO MEXICANO DEL SEGURO SOCIAL PARA EL BIENESTAR', ancho / 2, 12, { align: 'center' });
    doc.text('HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA', ancho / 2, 17, { align: 'center' });
    doc.setFontSize(13);
    doc.text(`INVENTARIO · ${area}`, ancho / 2, 25, { align: 'center' });
  };
  encabezado();
  const total = r.renglones.reduce((t, x) => t + x.cantidad, 0);
  const importe = r.renglones.reduce((t, x) => t + (x.importe ?? 0), 0);
  autoTable(doc, {
    startY: 31, theme: 'grid', styles: { fontSize: 8, cellPadding: 1.5 },
    body: [
      ['Generado', new Date(r.generado).toLocaleString('es-MX', { dateStyle: 'long', timeStyle: 'short' }) + (r.cerrado ? '' : ' · conteo todavía abierto')],
      ['Contaron', r.contaron.join(', ')],
      ['Claves · lotes · ' + unidad.toLowerCase(), `${new Set(r.renglones.map((x) => x.clave)).size} claves · ${r.renglones.length} renglones · ${total.toLocaleString('es-MX')} ${unidad.toLowerCase()}`],
      ['Importe total', pesos(importe)],
    ],
    columnStyles: { 0: { fontStyle: 'bold', cellWidth: 45 } },
  });
  const grupos = [...FUENTES, ...new Set(r.renglones.map((x) => x.fuente).filter((f) => !FUENTES.includes(f)))];
  const resumen = grupos.map((g) => {
    const de = r.renglones.filter((x) => x.fuente === g);
    const cantidad = de.reduce((t, x) => t + x.cantidad, 0);
    const imp = de.reduce((t, x) => t + (x.importe ?? 0), 0);
    return [g, new Set(de.map((x) => x.clave)).size, new Set(de.map((x) => x.clave + '|' + x.lote)).size, cantidad.toLocaleString('es-MX'),
      pesos(imp), importe ? `${((imp / importe) * 100).toFixed(1)} %` : '—'];
  });
  doc.setFont('helvetica', 'bold');
  doc.setFontSize(10);
  doc.text('Fuente de financiamiento', 10, (doc as unknown as { lastAutoTable: { finalY: number } }).lastAutoTable.finalY + 8);
  autoTable(doc, {
    startY: (doc as unknown as { lastAutoTable: { finalY: number } }).lastAutoTable.finalY + 10, theme: 'grid',
    styles: { fontSize: 8, cellPadding: 1.5 }, headStyles: { fillColor: [64, 64, 64] },
    head: [['Fuente', 'Claves', 'Lotes', unidad, 'Importe', '% del importe']], body: resumen,
    columnStyles: { 1: { halign: 'right' }, 2: { halign: 'right' }, 3: { halign: 'right' }, 4: { halign: 'right' }, 5: { halign: 'right' } },
  });
  doc.setFont('helvetica', 'bold');
  doc.setFontSize(10);
  doc.text('Detalle por estante', 10, (doc as unknown as { lastAutoTable: { finalY: number } }).lastAutoTable.finalY + 8);
  autoTable(doc, {
    startY: (doc as unknown as { lastAutoTable: { finalY: number } }).lastAutoTable.finalY + 10, margin: { top: 32, bottom: 14, left: 10, right: 10 },
    theme: 'grid', rowPageBreak: 'avoid', styles: { fontSize: 7, cellPadding: 1.2, valign: 'middle' }, headStyles: { fillColor: [64, 64, 64] },
    head: [['Estante', 'Clave', 'Descripción', 'Lote', 'Caducidad', unidad, 'Fuente', 'Importe']],
    body: r.renglones.map((x) => [x.estante ?? '—', x.clave, x.descripcion, x.lote, fecha(x.caducidad), x.cantidad.toLocaleString('es-MX'), x.fuente, pesos(x.importe)]),
    columnStyles: { 0: { cellWidth: 14 }, 1: { cellWidth: 25 }, 2: { cellWidth: 52 }, 3: { cellWidth: 26 }, 4: { cellWidth: 17 }, 5: { cellWidth: 14, halign: 'right' },
      6: { cellWidth: 26 }, 7: { cellWidth: 21.9, halign: 'right' } },
    willDrawPage: (d) => {
      if (d.pageNumber > 1) encabezado();
    },
  });
  let y = (doc as unknown as { lastAutoTable: { finalY: number } }).lastAutoTable.finalY + 22;
  const firmas = [...r.contaron, `Responsable de ${r.area === 'ALMACEN' ? 'Almacén' : 'Farmacia'}`];
  if (y + Math.ceil(firmas.length / 2) * 24 > 265) {
    doc.addPage();
    encabezado();
    y = 50;
  }
  firmas.forEach((nombre, i) => {
    const x = 15 + (i % 2) * 100;
    let yy = y + Math.floor(i / 2) * 24;
    if (yy > 262) {
      doc.addPage();
      encabezado();
      y = 50 - Math.floor(i / 2) * 24;
      yy = 50;
    }
    doc.line(x, yy, x + 80, yy);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(8);
    doc.text(nombre, x + 40, yy + 4, { align: 'center' });
    doc.text('(NOMBRE Y FIRMA)', x + 40, yy + 8, { align: 'center' });
  });
  const paginas = doc.getNumberOfPages();
  for (let p = 1; p <= paginas; p++) {
    doc.setPage(p);
    doc.setFontSize(7);
    doc.text(`Página ${p} de ${paginas}`, ancho - 10, 273, { align: 'right' });
  }
  return doc.output('blob');
}
