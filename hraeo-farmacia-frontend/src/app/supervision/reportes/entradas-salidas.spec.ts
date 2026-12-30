import { porPacienteYClave } from './entradas-salidas';

describe('porPacienteYClave', () => {
  it('suma lotes y recetas de un paciente, y no mezcla claves ni pacientes', () => {
    const p = { area: 'CONSULTA', receta: 'R1', paciente: 'ANA', expediente: '1', clave: 'A', descripcion: 'x', piezas: 2 };
    const filas = porPacienteYClave([p, { ...p, receta: 'R2', area: 'QUIROFANO', piezas: 3 }, { ...p, clave: 'B' }, { ...p, paciente: 'LUIS', expediente: '' }]);
    expect(filas.map((f) => [f['paciente'], f['clave'], f['piezas'], f['recetas']])).toEqual([['ANA', 'A', 5, 2], ['ANA', 'B', 2, 1], ['LUIS', 'A', 2, 1]]);
    expect(filas[0]['area']).toBe('Consulta general, Quirófano');
  });
});
