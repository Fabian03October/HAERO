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
          contadoPor: 'Ana', fuente: 'FONSABI · SAEAC', precio: 1.5, importe: 15 },
        { estante: 'B2', clave: '010.000.3826.00', descripcion: 'L-ornitina', lote: 'L2', caducidad: '2027-05-01', cantidad: 4,
          contadoPor: 'Luis', fuente: 'Compra del hospital', precio: 10, importe: 40 },
      ] });
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(buffer);
    expect(libro.worksheets.map((h) => h.name)).toEqual(['Resumen', 'Medicamentos']);
    const med = libro.getWorksheet('Medicamentos')!;
    // Columnas: Estante, Folio (HU58), Clave, Descripción, Lote, Caducidad, Piezas, Fuente...
    expect(med.getRow(1).getCell(8).value).toBe('Fuente');
    expect(med.getRow(2).getCell(7).value).toBe(10);
    expect(med.getRow(3).getCell(8).value).toBe('Compra del hospital');
    const todo = libro.worksheets.flatMap((h) => h.getSheetValues().flat().map(String)).join(' ');
    expect(todo).not.toContain('Ana');
    expect(todo).not.toContain('Luis');
  }, 30000);
});
