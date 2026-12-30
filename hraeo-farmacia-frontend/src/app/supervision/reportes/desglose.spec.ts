import { Partida, columnasDesglose, desglosar } from './desglose';

const p: Partida = { fecha: '2026-12-10T09:00:00', area: 'CONSULTA', receta: 'R1', paciente: 'ANA', expediente: '1', clave: 'A', descripcion: 'x', lote: 'L1', fuente: 'FONSABI · SAEAC', piezas: 2 };
const datos: Partida[] = [p, { ...p, lote: 'L2', receta: 'R2', area: 'QUIROFANO', piezas: 3 }, { ...p, clave: 'B' }, { ...p, paciente: 'LUIS', expediente: '', fecha: '2026-12-11T09:00:00' }];

describe('desglose de entregas', () => {
  it('por paciente y clave suma lotes y recetas, sin mezclar claves ni pacientes', () => {
    expect(desglosar(datos, ['clave', 'paciente']).map((f) => [f['paciente'], f['clave'], f['piezas'], f['recetas']]))
      .toEqual([['ANA', 'A', 5, 2], ['ANA', 'B', 2, 1], ['LUIS', 'A', 2, 1]]);
  });
  it('se puede partir por fuente, servicio o día, o no partir nada', () => {
    expect(desglosar(datos, ['fuente'])).toEqual([{ fuente: 'FONSABI · SAEAC', piezas: 9, pacientes: 2, recetas: 2, claves: 2 }]);
    expect(desglosar(datos, ['dia']).map((f) => [f['dia'], f['piezas']])).toEqual([['10/12/2026', 7], ['11/12/2026', 2]]);
    expect(desglosar(datos, [])[0]['piezas']).toBe(9);
    // El mismo número de lote en dos claves son dos lotes.
    expect(desglosar(datos, ['lote']).length).toBe(3);
  });
  it('las columnas son las de lo elegido y siempre las piezas', () => {
    expect(columnasDesglose(['lote', 'clave', 'paciente']).map((c) => c.id)).toEqual(['paciente', 'expediente', 'clave', 'descripcion', 'lote', 'recetas', 'piezas']);
  });
});
