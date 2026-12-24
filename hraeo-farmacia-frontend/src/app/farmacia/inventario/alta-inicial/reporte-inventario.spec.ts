import { armarReporteInventario } from './reporte-inventario';

describe('reporte de inventario', () => {
  it('arma el PDF con resumen, detalle y firmas', async () => {
    const pdf = await armarReporteInventario({ area: 'FARMACIA', generado: '2026-12-03T15:00:00', cerrado: true, contaron: ['Ana', 'Luis'],
      renglones: [{ estante: 'A1', clave: '010.000.0104.00', descripcion: 'Paracetamol', lote: 'L1', caducidad: '2028-01-31', cantidad: 10,
        contadoPor: 'Ana', fuente: 'FONSABI · SAEAC', precio: 1.5, importe: 15 }] });
    expect(pdf.size).toBeGreaterThan(1000);
  });

  it('arma el Excel con hoja Resumen y hoja Medicamentos, sin los nombres de quien contó', async () => {
    const { armarExcelInventario } = await import('./reporte-inventario');
    const ExcelJS = (await import('exceljs')).default;
    const buffer = await armarExcelInventario({ area: 'FARMACIA', generado: '2026-12-03T15:00:00', cerrado: true, contaron: ['Ana', 'Luis'],
      renglones: [
        { estante: 'A1', clave: '010.000.0104.00', descripcion: 'Paracetamol', lote: 'L1', caducidad: '2028-01-31', cantidad: 10,
          contadoPor: 'Ana', fuente: 'FONSABI · SAEAC', precio: 1.5, importe: 15, piezasPorCaja: 4 },
        { estante: 'B2', clave: '010.000.3826.00', descripcion: 'L-ornitina', lote: 'L2', caducidad: '2027-05-01', cantidad: 4,
          contadoPor: 'Luis', fuente: 'Compra del hospital', precio: 10, importe: 40 },
      ] });
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(buffer);
    expect(libro.worksheets.map((h) => h.name)).toEqual(['Resumen', 'Medicamentos']);
    const med = libro.getWorksheet('Medicamentos')!;
    // Columnas: Estante, Folio (HU58), Clave, Descripción, Lote, Caducidad, Piezas; en Farmacia siguen
    // piezas por caja, cajas completas y piezas sueltas, y luego Fuente...
    expect(med.getRow(1).getCell(2).value).toBe('Folio');
    expect(med.getRow(1).getCell(11).value).toBe('Fuente');
    expect(med.getRow(2).getCell(7).value).toBe(10);
    expect([8, 9, 10].map((c) => med.getRow(2).getCell(c).value)).toEqual([4, 2, 2]);
    // Sin piezas por caja en el catálogo, las columnas de cajas quedan vacías.
    expect([8, 9, 10].map((c) => med.getRow(3).getCell(c).value)).toEqual([null, null, null]);
    expect(med.getRow(3).getCell(11).value).toBe('Compra del hospital');
    // Los totales van debajo de su columna.
    expect(med.getRow(4).getCell(6).value).toBe('Total');
    expect(med.getRow(4).getCell(7).value).toEqual({ formula: 'SUBTOTAL(9,G2:G3)', result: 14 });
    expect(med.getRow(4).getCell(9).value).toEqual({ formula: 'SUBTOTAL(9,I2:I3)', result: 2 });
    expect(med.getRow(4).getCell(13).value).toEqual({ formula: 'SUBTOTAL(9,M2:M3)', result: 55 });
    const todo = libro.worksheets.flatMap((h) => h.getSheetValues().flat().map(String)).join(' ');
    expect(todo).not.toContain('Ana');
    expect(todo).not.toContain('Luis');
  }, 30000);

  it('en Almacén (ya cuenta cajas) el Excel no agrega columnas de cajas', async () => {
    const { armarExcelInventario } = await import('./reporte-inventario');
    const ExcelJS = (await import('exceljs')).default;
    const buffer = await armarExcelInventario({ area: 'ALMACEN', generado: '2026-12-03T15:00:00', cerrado: true, contaron: ['Ana'],
      renglones: [{ estante: 'A1', clave: '010.000.0104.00', descripcion: 'Paracetamol', lote: 'L1', caducidad: '2028-01-31', cantidad: 3,
        contadoPor: 'Ana', fuente: 'FONSABI · SAEAC', precio: 15, importe: 45, piezasPorCaja: 10 }] });
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(buffer);
    const med = libro.getWorksheet('Medicamentos')!;
    expect(med.getRow(1).getCell(7).value).toBe('Cajas');
    expect(med.getRow(1).getCell(8).value).toBe('Fuente');
  }, 30000);
});
