import { armarCedulaConteo } from './cedula-conteo';
import { RenglonConteo } from '../../farmacia-api';

describe('armarCedulaConteo', () => {
  it('arma una hoja por estante con clave, lote y caducidad', async () => {
    const r = (clave: string, lote: string, ubicacion: string | null) =>
      ({ clave, lote, ubicacion, medicamento: 'Paracetamol', caducidad: '2027-07-31' }) as RenglonConteo;
    const buffer = await armarCedulaConteo([r('010.000.2523.00', 'B2', 'Estante 6'), r('010.000.2018.00', 'A1', 'Estante 6'), r('010.000.0104.00', 'X', null)], 'FARMACIA', 2026);
    const ExcelJS = (await import('exceljs')).default;
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(buffer);
    expect(libro.worksheets.map((h) => h.name)).toEqual(['Estante 6', 'Sin estante']);
    const hoja = libro.getWorksheet('Estante 6')!;
    expect(hoja.getCell('A8').value).toBe('ANAQUEL y/o REFRIGERADOR No.:  ESTANTE 6');
    expect(hoja.getRow(10).values).toEqual([undefined, 'Estante 6', '010.000.2018.00', 'Paracetamol', 'A1', '31/07/2027', '', '', '']);
    expect(hoja.rowCount).toBe(11);
  }, 30000);
});
