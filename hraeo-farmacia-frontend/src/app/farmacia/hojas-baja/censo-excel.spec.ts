import { armarCenso, armarCensoPdf, fechaCenso } from './censo-excel';

describe('censo', () => {
  it('una hoja por área, ordenada por folio, con el formato de los químicos', async () => {
    const r = (area: string, folio: string) => ({ area, folio, dia: '2026-11-30', fecha: '2026-11-30T10:00', expediente: '1', apellidoPaterno: 'RIVERA',
      apellidoMaterno: 'X', nombre: 'JAZIVE', nacimiento: '1997-10-29', diagnostico: 'ENFERMEDAD RENAL' });
    expect(fechaCenso('2026-11-30')).toBe('30 DE NOVIEMBRE DEL 2026');
    const ExcelJS = (await import('exceljs')).default;
    const libro = new ExcelJS.Workbook();
    await libro.xlsx.load(await armarCenso([r('HOSPITALIZACION', '00001-V'), r('HOSPITALIZACION', '00002-M'), r('HOSPITALIZACION', '00001-M'), r('VENTANILLA', '00001-M')], '2026-11-30', '2026-11-30'));
    expect(libro.worksheets.map((h) => h.name)).toEqual(['HOSPITALIZACIÓN', 'VENTANILLA']);
    const hosp = libro.getWorksheet('HOSPITALIZACIÓN')!;
    expect(hosp.getRow(5).values).toEqual([undefined, 'RIVERA', 'X', 'JAZIVE', '29/10/1997', 'ENFERMEDAD RENAL', '00001-M']);
    expect(hosp.getRow(6).getCell(6).value).toBe('00002-M');
    expect(hosp.getRow(7).getCell(6).value).toBe('00001-V');
  }, 30000);

  it('también en PDF', async () => {
    const pdf = await armarCensoPdf([{ area: 'VENTANILLA', folio: '00001-M', dia: '2026-12-02', fecha: '2026-12-02T12:00', expediente: '1', apellidoPaterno: 'A',
      apellidoMaterno: 'B', nombre: 'C', nacimiento: null, diagnostico: null }], '2026-12-02', '2026-12-02');
    expect(pdf.size).toBeGreaterThan(1000);
  }, 30000);

  it('en PDF, una semana sale con un censo por cada día', async () => {
    const r = (dia: string) => ({ area: 'VENTANILLA', folio: '00001-M', dia, fecha: dia + 'T09:00', expediente: '1', apellidoPaterno: 'A',
      apellidoMaterno: 'B', nombre: 'C', nacimiento: null, diagnostico: null });
    const pdf = await armarCensoPdf([r('2026-12-02'), r('2026-11-30'), r('2026-12-01')], '2026-11-30', '2026-12-06');
    const texto = await pdf.text();
    expect(texto.match(/\/Type \/Page\b/g)?.length).toBe(3);
  }, 30000);
});
