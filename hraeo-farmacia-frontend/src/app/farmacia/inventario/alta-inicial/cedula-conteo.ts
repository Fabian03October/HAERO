import { RenglonConteo } from '../../farmacia-api';

// Cédula de conteo (formato del inventario anual): una hoja por estante con lo ya escaneado y los tres conteos en blanco.
export async function armarCedulaConteo(renglones: RenglonConteo[], area: string, anio: number): Promise<ArrayBuffer> {
  const ExcelJS = (await import('exceljs')).default;
  const libro = new ExcelJS.Workbook();
  const borde = { style: 'thin' as const, color: { argb: 'FF808080' } };
  const bordes = { top: borde, left: borde, bottom: borde, right: borde };
  const porEstante = new Map<string, RenglonConteo[]>();
  for (const r of renglones) {
    const nombre = r.ubicacion?.trim() || 'Sin estante';
    porEstante.set(nombre, [...(porEstante.get(nombre) ?? []), r]);
  }
  const usados = new Set<string>();
  for (const [estante, lista] of [...porEstante].sort(([a], [b]) => a.localeCompare(b, 'es', { numeric: true }))) {
    // Excel: máximo 31 caracteres, sin : \ / ? * [ ] y sin repetir.
    let nombreHoja = estante.replace(/[:\\/?*[\]]/g, '-').slice(0, 31);
    for (let i = 2; usados.has(nombreHoja.toLowerCase()); i++) nombreHoja = `${estante.slice(0, 27)} (${i})`;
    usados.add(nombreHoja.toLowerCase());
    const hoja = libro.addWorksheet(nombreHoja, {
      views: [{ showGridLines: false }],
      pageSetup: { orientation: 'landscape', paperSize: 1 as never, fitToPage: true, fitToWidth: 1, fitToHeight: 0, printTitlesRow: '9:9' },
    });
    hoja.columns = [12, 18, 60, 20, 14, 14, 14, 14].map((width) => ({ width }));
    const titulos = [
      'SERVICIOS DE SALUD DEL INSTITUTO MEXICANO DEL SEGURO SOCIAL PARA EL BIENESTAR',
      'HOSPITAL REGIONAL DE ALTA ESPECIALIDAD DE OAXACA',
      '',
      'CÉDULA DE CONTEO',
      `INVENTARIO ANUAL ${anio}`,
    ];
    titulos.forEach((t, i) => {
      hoja.mergeCells(i + 1, 1, i + 1, 8);
      const c = hoja.getCell(i + 1, 1);
      c.value = t;
      c.font = { bold: true, size: 11 };
      c.alignment = { horizontal: 'center' };
    });
    hoja.mergeCells('A7:E7');
    hoja.getCell('A7').value = `UBICACIÓN:  ${area}`;
    hoja.mergeCells('A8:E8');
    hoja.getCell('A8').value = `ANAQUEL y/o REFRIGERADOR No.:  ${estante.toUpperCase()}`;
    hoja.mergeCells('F7:H7');
    hoja.getCell('F7').value = 'FECHA';
    hoja.getCell('F7').alignment = { horizontal: 'center' };
    hoja.mergeCells('F8:H8');
    for (const celda of ['A7', 'A8', 'F7', 'F8']) {
      hoja.getCell(celda).font = { bold: true };
      hoja.getCell(celda).border = bordes;
    }
    const encabezado = hoja.getRow(9);
    encabezado.values = ['ESTANTE', 'CLAVE', 'DESCRIPCIÓN', 'LOTE', 'CADUCIDAD', 'PRIMER CONTEO', 'SEGUNDO CONTEO', 'TERCER CONTEO'];
    encabezado.height = 30;
    encabezado.eachCell((c) => {
      c.font = { bold: true };
      c.alignment = { horizontal: 'center', vertical: 'middle', wrapText: true };
      c.fill = { type: 'pattern', pattern: 'solid', fgColor: { argb: 'FFD9D9D9' } };
      c.border = bordes;
    });
    const ordenados = [...lista].sort((a, b) => a.clave.localeCompare(b.clave) || a.lote.localeCompare(b.lote));
    for (const r of ordenados) {
      const [y, m, d] = r.caducidad.slice(0, 10).split('-');
      const fila = hoja.addRow([estante, r.clave, r.medicamento, r.lote, `${d}/${m}/${y}`, '', '', '']);
      fila.height = 45;
      fila.eachCell({ includeEmpty: true }, (c, col) => {
        c.alignment = { horizontal: col === 3 ? 'left' : 'center', vertical: 'middle', wrapText: true };
        c.border = bordes;
      });
    }
  }
  if (!libro.worksheets.length) libro.addWorksheet('Sin registros');
  return libro.xlsx.writeBuffer() as Promise<ArrayBuffer>;
}
