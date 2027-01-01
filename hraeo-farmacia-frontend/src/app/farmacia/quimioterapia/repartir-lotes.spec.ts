import { repartirPiezas } from './repartir-lotes';

describe('repartirPiezas', () => {
  const lotes = [{ lote: 'B', caducidad: '2028-07-31', piezas: 40 }, { lote: 'A', caducidad: '2027-10-31', piezas: 1 }, { lote: 'C', caducidad: '2028-08-31', piezas: 24 }];
  const r = (piezas: number, elegido = '') => [...repartirPiezas(lotes, piezas, elegido)];

  it('si el lote no alcanza, lo demás sale del que sigue en caducar', () => {
    expect(r(2, 'A')).toEqual([['A', 1], ['B', 1]]);
    expect(r(2)).toEqual([['A', 1], ['B', 1]]);
    expect(r(42)).toEqual([['A', 1], ['B', 40], ['C', 1]]);
  });

  it('un lote que ya caducó solo sale si se elige', () => {
    const conCaduco = [{ lote: 'V', caducidad: '2026-12-20', piezas: 5, caducoDespues: true }, ...lotes];
    expect([...repartirPiezas(conCaduco, 1)]).toEqual([['A', 1]]);
    expect([...repartirPiezas(conCaduco, 1, 'V')]).toEqual([['V', 1]]);
  });
});
