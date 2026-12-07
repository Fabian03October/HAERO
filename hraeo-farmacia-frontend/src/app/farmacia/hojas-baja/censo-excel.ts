// Censo de folios internos de Farmacia (formato de los químicos): una hoja por área, con la fecha arriba y
// apellido paterno, apellido materno, nombre, fecha de nacimiento, diagnóstico y folio.
export interface RenglonCenso {
  area: string;
  // 00012-M: número de la serie del área y turno (M mañana, V tarde, D diurno).
  folio: string;
  // Día del surtido (Hospitalización: el de la hoja), "2026-11-30".
  dia: string;
  fecha: string;
  expediente: string | null;
  apellidoPaterno: string | null;
  apellidoMaterno: string | null;
  nombre: string | null;
  nacimiento: string | null;
  diagnostico: string | null;
}

/** Mañana, tarde y diurno, y en cada turno por número. */
export function ordenFolio(a: RenglonCenso, b: RenglonCenso): number {
  const turno = (f: string) => 'MVD'.indexOf(f.slice(-1));
  return turno(a.folio) - turno(b.folio) || parseInt(a.folio, 10) - parseInt(b.folio, 10);
}

const NOMBRE_AREA: Record<string, string> = { VENTANILLA: 'VENTANILLA', HOSPITALIZACION: 'HOSPITALIZACIÓN', QUIMIOTERAPIA: 'QUIMIOTERAPIA' };
const MESES = ['ENERO', 'FEBRERO', 'MARZO', 'ABRIL', 'MAYO', 'JUNIO', 'JULIO', 'AGOSTO', 'SEPTIEMBRE', 'OCTUBRE', 'NOVIEMBRE', 'DICIEMBRE'];

// "2026-11-30" → "30 DE NOVIEMBRE DEL 2026"
export function fechaCenso(iso: string): string {
  const [a, m, d] = iso.slice(0, 10).split('-');
  return `${Number(d)} DE ${MESES[Number(m) - 1]} DEL ${a}`;
}

const dma = (iso: string | null) => (iso ? iso.slice(0, 10).split('-').reverse().join('/') : '');

export async function armarCenso(renglones: RenglonCenso[], desde: string, hasta: string): Promise<ArrayBuffer> {
  const ExcelJS = (await import('exceljs')).default;
  const libro = new ExcelJS.Workbook();
  const borde = { style: 'thin' as const, color: { argb: 'FF808080' } };
  const bordes = { top: borde, left: borde, bottom: borde, right: borde };
  const periodo = desde === hasta ? fechaCenso(desde) : `${fechaCenso(desde)} AL ${fechaCenso(hasta)}`;
  const porArea = new Map<string, RenglonCenso[]>();
  for (const r of renglones) porArea.set(r.area, [...(porArea.get(r.area) ?? []), r]);
  if (!porArea.size) porArea.set('SIN FOLIOS', []);
  for (const [area, lista] of porArea) {
    const hoja = libro.addWorksheet(NOMBRE_AREA[area] ?? area, {
      views: [{ showGridLines: false }],
      pageSetup: { orientation: 'portrait', paperSize: 1 as never, fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: '4:4' },
    });
    hoja.columns = [18, 18, 24, 14, 46, 10].map((width) => ({ width }));
    [['HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA', 1], [`CENSO ${NOMBRE_AREA[area] ?? area} · ${periodo}`, 2]].forEach(([texto, fila]) => {
      hoja.mergeCells(fila as number, 1, fila as number, 6);
      const c = hoja.getCell(fila as number, 1);
      c.value = texto as string;
      c.font = { bold: true, size: 12 };
      c.alignment = { horizontal: 'center' };
    });
    const enc = hoja.getRow(4);
    enc.values = ['APELLIDO PATERNO', 'APELLIDO MATERNO', 'NOMBRE', 'FECHA DE NACIMIENTO', 'DIAGNÓSTICO', 'FOLIO'];
    enc.height = 30;
    enc.eachCell((c) => {
      c.font = { bold: true, color: { argb: 'FFFFFFFF' } };
      c.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FF404040' } };
      c.alignment = { horizontal: 'center', vertical: 'middle', wrapText: true };
      c.border = bordes;
    });
    for (const r of [...lista].sort(ordenFolio)) {
      const fila = hoja.addRow([r.apellidoPaterno ?? '', r.apellidoMaterno ?? '', r.nombre ?? '', dma(r.nacimiento), r.diagnostico ?? '', r.folio]);
      fila.eachCell({ includeEmpty: true }, (c, col) => {
        c.alignment = { vertical: 'middle', wrapText: true, horizontal: col === 4 || col === 6 ? 'center' : 'left' };
        c.border = bordes;
        if (col === 6) c.font = { bold: true, size: 12 };
      });
    }
  }
  return libro.xlsx.writeBuffer() as Promise<ArrayBuffer>;
}

/**
 * El mismo censo en PDF (carta vertical): una sección por DÍA y área (si se eligen varios días, cada día sale con su propio
 * censo), cada una en hoja nueva; el encabezado se repite.
 */
export async function armarCensoPdf(renglones: RenglonCenso[], desde: string, hasta: string): Promise<Blob> {
  const { jsPDF } = await import('jspdf');
  const autoTable = (await import('jspdf-autotable')).default;
  const doc = new jsPDF({ unit: 'mm', format: 'letter' });
  const periodo = desde === hasta ? fechaCenso(desde) : `${fechaCenso(desde)} AL ${fechaCenso(hasta)}`;
  const secciones = new Map<string, RenglonCenso[]>();
  for (const r of [...renglones].sort((x, y) => x.dia.localeCompare(y.dia) || x.area.localeCompare(y.area))) {
    const llave = `${r.dia}|${r.area}`;
    secciones.set(llave, [...(secciones.get(llave) ?? []), r]);
  }
  if (!secciones.size) secciones.set('|SIN FOLIOS', []);
  [...secciones].forEach(([llave, lista], i) => {
    if (i) doc.addPage();
    const [dia, area] = llave.split('|');
    const titulo = `CENSO ${NOMBRE_AREA[area] ?? area} · ${dia ? fechaCenso(dia) : periodo}`;
    autoTable(doc, {
      head: [['APELLIDO PATERNO', 'APELLIDO MATERNO', 'NOMBRE', 'FECHA DE NACIMIENTO', 'DIAGNÓSTICO', 'FOLIO']],
      body: [...lista].sort(ordenFolio)
        .map((r) => [r.apellidoPaterno ?? '', r.apellidoMaterno ?? '', r.nombre ?? '', dma(r.nacimiento), r.diagnostico ?? '', r.folio]),
      startY: 26,
      margin: { top: 26, left: 10, right: 10, bottom: 14 },
      theme: 'grid',
      styles: { fontSize: 8, cellPadding: 1.6, valign: 'middle', lineColor: [128, 128, 128], lineWidth: 0.2, textColor: 0 },
      headStyles: { fillColor: [64, 64, 64], textColor: 255, fontStyle: 'bold', halign: 'center' },
      columnStyles: { 0: { cellWidth: 30 }, 1: { cellWidth: 30 }, 2: { cellWidth: 38 }, 3: { cellWidth: 22, halign: 'center' },
        4: { cellWidth: 56 }, 5: { cellWidth: 19.9, halign: 'center', fontStyle: 'bold', fontSize: 10 } },
      willDrawPage: () => {
        doc.setFont('helvetica', 'bold');
        doc.setFontSize(11);
        doc.text('HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA', 107.95, 12, { align: 'center' });
        doc.setFontSize(10);
        doc.text(titulo, 107.95, 19, { align: 'center' });
      },
    });
  });
  const total = doc.getNumberOfPages();
  for (let p = 1; p <= total; p++) {
    doc.setPage(p);
    doc.setFont('helvetica', 'normal');
    doc.setFontSize(7);
    doc.text(`Página ${p} de ${total}`, 205.9, 273, { align: 'right' });
  }
  return doc.output('blob');
}
