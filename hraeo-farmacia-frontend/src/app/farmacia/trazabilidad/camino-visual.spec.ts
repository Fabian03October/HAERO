import { EntregaCamino, porArea, porDia } from './camino-visual';

const e = (x: Partial<EntregaCamino>): EntregaCamino => ({ fecha: '24/12/26, 10:15', paciente: 'A', expediente: '1', clave: 'K', lote: 'L', piezas: 1, folio: 'F', fuente: 'HAERO', area: 'Ventanilla', ...x });

describe('camino visual', () => {
  it('junta por área y por paciente, de mayor a menor', () => {
    const r = porArea([e({}), e({ piezas: 4, paciente: 'B', expediente: '2' }), e({ piezas: 2 }), e({ area: null, fuente: 'Intelisis', piezas: 9 })]);
    expect(r.map((a) => [a.area, a.piezas])).toEqual([['Farmacia (Intelisis)', 9], ['Ventanilla', 7]]);
    expect(r[1].pacientes.map((p) => [p.entrega.paciente, p.piezas, p.veces])).toEqual([['B', 4, 1], ['A', 3, 2]]);
  });
  it('junta por día lo que recibió un paciente', () => {
    expect(porDia([e({}), e({ fecha: '24/12/26, 18:00', piezas: 5 }), e({ fecha: '20/12/26' })]).map((d) => [d.dia, d.piezas])).toEqual([['24/12/26', 6], ['20/12/26', 1]]);
  });
});
