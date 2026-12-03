import { armarCenso, armarCensoPdf, fechaCenso } from './censo-excel';

describe('censo', () => {
  it('una hoja por área, ordenada por folio, con el formato de los químicos', async () => {
    const r = (area: string, folio: number) => ({ area, folio, fecha: '2026-11-30T10:00', expediente: '1', apellidoPaterno: 'RIVERA',
      apellidoMaterno: 'X', nombre: 'JAZIVE', nacimiento: '1997-10-29', diagnostico: 'ENFERMEDAD RENAL' });
    expect(fechaCenso('2026-11-30')).toBe('30 DE NOVIEMBRE DEL 2026');
    const ExcelJS = (await import('exceljs')).default;
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(await armarCenso([r('HOSPITALIZACION', 45633), r('HOSPITALIZACION', 45632), r('VENTANILLA', 41380)], '2026-11-30', '2026-11-30'));
    expect(libro.worksheets.map((h) => h.name)).toEqual(['HOSPITALIZACIÓN', 'VENTANILLA']);
    const hosp = libro.getWorksheet('HOSPITALIZACIÓN')!;
    expect(hosp.getRow(5).values).toEqual([undefined, 'RIVERA', 'X', 'JAZIVE', '29/10/1997', 'ENFERMEDAD RENAL', 45632]);
  });

  it('también en PDF', async () => {
    const pdf = await armarCensoPdf([{ area: 'VENTANILLA', folio: 41380, fecha: '2026-12-02T12:00', expediente: '1', apellidoPaterno: 'A',
      apellidoMaterno: 'B', nombre: 'C', nacimiento: null, diagnostico: null }], '2026-12-02', '2026-12-02');
    expect(pdf.size).toBeGreaterThan(1000);
  });
});
