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
  /** Piezas que trae la caja de la clave (catálogo); null si no se conoce. */
  piezasPorCaja?: number | null;
}

/** Farmacia cuenta piezas: cuántas cajas completas son y cuántas piezas quedan sueltas (null si no se sabe cuántas trae la caja). */
export function enCajas(x: RenglonInventario): { completas: number; sueltas: number } | null {
  const ppc = x.piezasPorCaja ?? 0;
  if (ppc <= 1) return null;
  return { completas: Math.floor(x.cantidad / ppc), sueltas: x.cantidad % ppc };
}
const textoCajas = (x: RenglonInventario) => {
  const c = enCajas(x);
  if (!c) return '—';
  return c.sueltas ? `${c.completas} cj + ${c.sueltas} pz` : `${c.completas} cj`;
};
export interface ReporteInventario {
  area: string;
  generado: string;
  cerrado: boolean;
  contaron: string[];
  renglones: RenglonInventario[];
  // HU58: estante → folio de inventario.
  folios?: Record<string, string>;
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

/** Pide el reporte al servidor y lo descarga en Excel (para filtrar por fuente, estante, caducidad…). */
export async function descargarExcelInventario(api: FarmaciaApi, area: AreaConteo): Promise<void> {
  const buffer = await armarExcelInventario(await firstValueFrom(api.reporteInventario(area)));
  const url = URL.createObjectURL(new Blob([buffer], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }));
  const enlace = document.createElement('a');
  enlace.href = url;
  enlace.download = `Inventario ${area === 'almacen' ? 'Almacen' : 'Farmacia'}.xlsx`;
  enlace.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

const FUENTES = ['Compra del hospital', 'FONSABI · SADMI', 'FONSABI · SAEAC', 'FONSABI · SFAS', 'FONSABI · SAEPGC', 'Traspaso IMSS', 'Otra donación'];

/** Totales por fuente de financiamiento (los mismos en el PDF y en el Excel). */
function resumenPorFuente(r: ReporteInventario) {
  const importe = r.renglones.reduce((t, x) => t + (x.importe ?? 0), 0);
  const grupos = [...FUENTES, ...new Set(r.renglones.map((x) => x.fuente).filter((f) => !FUENTES.includes(f)))];
  return grupos.map((fuente) => {
    const de = r.renglones.filter((x) => x.fuente === fuente);
    const imp = de.reduce((t, x) => t + (x.importe ?? 0), 0);
    return {
      fuente,
      claves: new Set(de.map((x) => x.clave)).size,
      lotes: new Set(de.map((x) => x.clave + '|' + x.lote)).size,
      cantidad: de.reduce((t, x) => t + x.cantidad, 0),
      importe: imp,
      porcentaje: importe ? imp / importe : null,
    };
  });
}

/**
 * Excel del inventario: hoja "Resumen" (datos generales y fuente de financiamiento) y hoja "Medicamentos"
 * (un renglón por lote, con filtros). Sin firmas ni nombres de quien contó: es para trabajar los datos.
 */
export async function armarExcelInventario(r: ReporteInventario): Promise<ArrayBuffer> {
  const ExcelJS = (await import('exceljs')).default;
  const libro = new ExcelJS.Workbook();
  const area = r.area === 'ALMACEN' ? 'ALMACÉN' : 'FARMACIA';
  const unidad = r.area === 'ALMACEN' ? 'Cajas' : 'Piezas';
  const guinda = 'FF611232';
  const borde = { style: 'thin' as const, color: { argb: 'FFBBBBBB' } };
  const bordes = { top: borde, bottom: borde, left: borde, right: borde };
  const MONEDA = '"$"#,##0.00';
  const encabezar = (fila: import('exceljs').Row) =>
    fila.eachCell((c) => {
      c.font = { bold: true, color: { argb: 'FFFFFFFF' } };
      c.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: guinda } };
      c.alignment = { vertical: 'middle', horizontal: 'center', wrapText: true };
      c.border = bordes;
    });

  // ----- Hoja 1: Resumen -----
  const res = libro.addWorksheet('Resumen', { pageSetup: { fitToPage: true, fitToWidth: 1, fitToHeight: 0 } });
  res.columns = [{ width: 30 }, { width: 12 }, { width: 12 }, { width: 14 }, { width: 20 }, { width: 15 }];
  res.addRow(['SERVICIOS DE SALUD DEL INSTITUTO MEXICANO DEL SEGURO SOCIAL PARA EL BIENESTAR']).font = { bold: true, size: 12 };
  res.addRow(['HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA']).font = { bold: true, size: 12 };
  res.addRow([`INVENTARIO · ${area}`]).font = { bold: true, size: 13, color: { argb: guinda } };
  res.addRow([]);
  const total = r.renglones.reduce((t, x) => t + x.cantidad, 0);
  const importe = r.renglones.reduce((t, x) => t + (x.importe ?? 0), 0);
  const datos: [string, string | number][] = [
    ['Generado', new Date(r.generado).toLocaleString('es-MX', { dateStyle: 'long', timeStyle: 'short' }) + (r.cerrado ? '' : ' · conteo todavía abierto')],
    ['Claves', new Set(r.renglones.map((x) => x.clave)).size],
    ['Lotes (renglones)', r.renglones.length],
    [unidad, total],
    ['Importe total', importe],
  ];
  for (const [etiqueta, valor] of datos) {
    const fila = res.addRow([etiqueta, valor]);
    fila.getCell(1).font = { bold: true };
    fila.getCell(2).alignment = { horizontal: 'left' };
    if (etiqueta === 'Importe total') fila.getCell(2).numFmt = MONEDA;
    else if (typeof valor === 'number') fila.getCell(2).numFmt = '#,##0';
  }
  res.addRow([]);
  res.addRow(['Fuente de financiamiento']).font = { bold: true, size: 12, color: { argb: guinda } };
  encabezar(res.addRow(['Fuente', 'Claves', 'Lotes', unidad, 'Importe', '% del importe']));
  for (const g of resumenPorFuente(r)) {
    const fila = res.addRow([g.fuente, g.claves, g.lotes, g.cantidad, g.importe, g.porcentaje]);
    fila.eachCell({ includeEmpty: true }, (c) => (c.border = bordes));
    fila.getCell(2).numFmt = fila.getCell(3).numFmt = fila.getCell(4).numFmt = '#,##0';
    fila.getCell(5).numFmt = MONEDA;
    fila.getCell(6).numFmt = '0.0%';
  }

  // ----- Hoja 2: Medicamentos -----
  const med = libro.addWorksheet('Medicamentos', {
    views: [{ state: 'frozen', ySplit: 1 }],
    pageSetup: { orientation: 'landscape', fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: '1:1' },
  });
  // Farmacia (piezas) lleva también las cajas: piezas por caja, cajas completas y piezas sueltas.
  const conCajas = r.area !== 'ALMACEN';
  const extra = conCajas ? 3 : 0;
  med.columns = [{ width: 12 }, { width: 14 }, { width: 17 }, { width: 60 }, { width: 22 }, { width: 12 }, { width: 11 },
    ...(conCajas ? [{ width: 11 }, { width: 11 }, { width: 11 }] : []), { width: 24 }, { width: 14 }, { width: 17 }];
  encabezar(med.addRow(['Estante', 'Folio', 'Clave', 'Descripción', 'Lote', 'Caducidad', unidad,
    ...(conCajas ? ['Piezas por caja', 'Cajas completas', 'Piezas sueltas'] : []), 'Fuente', 'Precio', 'Importe']));
  for (const x of r.renglones) {
    const [a, m, d] = x.caducidad.slice(0, 10).split('-').map(Number);
    const cajas = enCajas(x);
    const fila = med.addRow([x.estante ?? '', (x.estante && r.folios?.[x.estante]) || '', x.clave, x.descripcion, x.lote, a ? new Date(Date.UTC(a, m - 1, d)) : x.caducidad, x.cantidad,
      ...(conCajas ? [cajas ? x.piezasPorCaja : null, cajas?.completas ?? null, cajas?.sueltas ?? null] : []), x.fuente, x.precio, x.importe]);
    fila.eachCell({ includeEmpty: true }, (c) => {
      c.border = bordes;
      c.alignment = { vertical: 'top' };
    });
    fila.getCell(4).alignment = { vertical: 'top', wrapText: true };
    fila.getCell(6).numFmt = 'dd/mm/yyyy';
    for (let c = 7; c <= 7 + extra; c++) fila.getCell(c).numFmt = '#,##0';
    fila.getCell(9 + extra).numFmt = fila.getCell(10 + extra).numFmt = MONEDA;
  }
  const ultima = r.renglones.length + 1;
  const col = (n: number) => String.fromCharCode(64 + n);
  med.autoFilter = { from: { row: 1, column: 1 }, to: { row: ultima, column: 10 + extra } };
  const totalCajas = r.renglones.reduce((t, x) => t + (enCajas(x)?.completas ?? 0), 0);
  const totales = med.addRow(['', '', '', '', '', 'Total', { formula: `SUBTOTAL(9,G2:G${ultima})`, result: total },
    ...(conCajas ? ['', { formula: `SUBTOTAL(9,I2:I${ultima})`, result: totalCajas }, ''] : []), '', '',
    { formula: `SUBTOTAL(9,${col(10 + extra)}2:${col(10 + extra)}${ultima})`, result: importe }]);
  totales.font = { bold: true };
  totales.getCell(7).numFmt = '#,##0';
  if (conCajas) totales.getCell(9).numFmt = '#,##0';
  totales.getCell(10 + extra).numFmt = MONEDA;

  return (await libro.xlsx.writeBuffer()) as ArrayBuffer;
}
const pesos = (n: number | null) => (n == null ? '—' : n.toLocaleString('es-MX', { style: 'currency', currency: 'MXN' }));
const fecha = (iso: string) => iso.slice(0, 10).split('-').reverse().join('/');

export async function armarReporteInventario(r: ReporteInventario): Promise<Blob> {
  const { jsPDF } = await import('jspdf');
  const autoTable = (await import('jspdf-autotable')).default;
  const doc = new jsPDF({ unit: 'mm', format: 'letter' });
  const ancho = 215.9;
  const area = r.area === 'ALMACEN' ? 'ALMACÉN' : 'FARMACIA';
  const unidad = r.area === 'ALMACEN' ? 'Cajas' : 'Piezas';
  const estanteConFolio = (x: RenglonInventario) => {
    if (!x.estante) return '—';
    const folio = r.folios?.[x.estante];
    return folio ? `${x.estante} · ${folio}` : x.estante;
  };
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
  const resumen = resumenPorFuente(r).map((g) => [g.fuente, g.claves, g.lotes, g.cantidad.toLocaleString('es-MX'),
    pesos(g.importe), g.porcentaje == null ? '—' : `${(g.porcentaje * 100).toFixed(1)} %`]);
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
    ...(r.area === 'ALMACEN'
      ? {
          head: [['Estante', 'Clave', 'Descripción', 'Lote', 'Caducidad', unidad, 'Fuente', 'Importe']],
          body: r.renglones.map((x) => [estanteConFolio(x), x.clave, x.descripcion, x.lote, fecha(x.caducidad), x.cantidad.toLocaleString('es-MX'), x.fuente, pesos(x.importe)]),
          columnStyles: { 0: { cellWidth: 14 }, 1: { cellWidth: 25 }, 2: { cellWidth: 52 }, 3: { cellWidth: 26 }, 4: { cellWidth: 17 }, 5: { cellWidth: 14, halign: 'right' as const },
            6: { cellWidth: 26 }, 7: { cellWidth: 21.9, halign: 'right' as const } },
        }
      : {
          // Farmacia: piezas y, al lado, cuántas cajas son (cj = cajas completas, pz = piezas sueltas).
          head: [['Estante', 'Clave', 'Descripción', 'Lote', 'Caducidad', unidad, 'Cajas', 'Fuente', 'Importe']],
          body: r.renglones.map((x) => [estanteConFolio(x), x.clave, x.descripcion, x.lote, fecha(x.caducidad), x.cantidad.toLocaleString('es-MX'), textoCajas(x), x.fuente, pesos(x.importe)]),
          columnStyles: { 0: { cellWidth: 14 }, 1: { cellWidth: 25 }, 2: { cellWidth: 44 }, 3: { cellWidth: 24 }, 4: { cellWidth: 17 }, 5: { cellWidth: 14, halign: 'right' as const },
            6: { cellWidth: 18, halign: 'right' as const }, 7: { cellWidth: 22 }, 8: { cellWidth: 17.9, halign: 'right' as const } },
        }),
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
