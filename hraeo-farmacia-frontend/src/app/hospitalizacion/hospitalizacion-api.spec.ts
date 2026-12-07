import { llaveIndicacion } from './hospitalizacion-api';

// La indicación marcada en el historial (clave, medicamento, folio) debe encontrar su renglón en la hoja impresa.
describe('llaveIndicacion', () => {
  it('usa clave y folio; sin clave, el nombre del medicamento', () => {
    expect(llaveIndicacion('010.000.0104.00', 'PARACETAMOL', 12)).toBe('010.000.0104.00|12');
    expect(llaveIndicacion(null, 'SOLUCION HARTMANN', null)).toBe('SOLUCION HARTMANN|');
  });
  it('distingue la misma clave en dos indicaciones', () => {
    expect(llaveIndicacion('X', 'A', 1)).not.toBe(llaveIndicacion('X', 'A', 2));
  });
});
