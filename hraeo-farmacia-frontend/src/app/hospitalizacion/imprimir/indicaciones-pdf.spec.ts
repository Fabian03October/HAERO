import { HojaIndicaciones } from '../hospitalizacion-api';
import { pdfIndicaciones } from './indicaciones-pdf';

const hoja = (id: number, meds: number): HojaIndicaciones => ({
  idIngreso: id, paciente: 'PACIENTE ' + id, sexo: 'F', edad: '40', fechaNacimiento: '1986-01-01', expediente: '123', cama: 'C-' + id, area: 'HQx',
  fechaImpresion: '2026-12-07T09:00:00', indicacionesGenerales: ['Signos vitales'],
  medicamentosPorHorario: Array.from({ length: meds }, (_, i) => ({ clave: '010.000.0104.00', descripcion: 'PARACETAMOL ' + i, indicacion: '1 g Vía oral Cada 8 horas;', nota: null, externo: false, folio: i })),
  medicamentosPorInfusion: [], desayuno: null, comida: null, cena: null, medicoTratante: null, medicoAdscrito: null, intelisisDisponible: true,
} as HojaIndicaciones);

describe('pdfIndicaciones', () => {
  it('cada paciente empieza en hoja nueva y el que no cabe sigue en otra', () => {
    const doc = pdfIndicaciones([hoja(1, 3), hoja(2, 40)], 'INDICACIONES', (v) => v, (v) => v ?? '');
    expect(doc.getNumberOfPages()).toBeGreaterThanOrEqual(3);
  });
  it('lo desmarcado no sale', () => {
    const todo = pdfIndicaciones([hoja(1, 40)], 'X', (v) => v, (v) => v ?? '');
    const nada = pdfIndicaciones([hoja(1, 40)], 'X', (v) => v, (v) => v ?? '', () => false);
    expect(nada.getNumberOfPages()).toBeLessThan(todo.getNumberOfPages());
  });
});
