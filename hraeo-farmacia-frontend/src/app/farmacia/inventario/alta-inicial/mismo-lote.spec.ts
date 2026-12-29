import { avisoMismoLote, piezasPorPoner } from './mismo-lote';

const r = (id: number, ubicacion: string, cantidad: number | null) =>
  ({ id, ubicacion, cantidad, clave: '010.000.5107.00', lote: '504367 SAEAC SCC', piezasPorCaja: 2 });

describe('mismo lote en varios estantes', () => {
  it('no avisa si el lote está en un solo estante', () => {
    const a = r(1, '3-C', 5);
    expect(avisoMismoLote(a, [a])).toBeNull();
    expect(piezasPorPoner(a, [a], 18)).toBe(18);
  });

  it('dice en qué otros estantes está aunque no tengan cantidad', () => {
    const a = r(1, '3-C', null);
    expect(avisoMismoLote(a, [a, r(2, '4-B', null)])).toEqual({ texto: 'Este lote también está en 4-B', conCantidad: false });
  });

  it('avisa la cantidad ya puesta y sugiere solo lo que falta', () => {
    const a = r(1, '3-C', null);
    const lote = [a, r(2, '4-B', null), r(3, '6-A', 5)];
    expect(avisoMismoLote(a, lote)?.texto).toContain('6-A: 5');
    expect(piezasPorPoner(a, lote, 18)).toBe(8);
    expect(piezasPorPoner(a, [a, r(3, '6-A', 9)], 18)).toBe(0);
    expect(piezasPorPoner(a, [a, r(3, '6-A', 12)], 18)).toBe(0);
  });

  it('con el total de Intelisis dice cuánto falta aquí para completarlo', () => {
    const a = r(1, 'SECTOR 2', null);
    // 600 cajas en Intelisis (1200 pz, 2 por caja); 250 ya en SECTOR 4 → faltan 350.
    expect(avisoMismoLote(a, [a, r(2, 'SECTOR 4', 250)], 1200)?.texto)
      .toBe('Este lote ya tiene SECTOR 4: 250. Intelisis: 600 en total, faltan 350 aquí para completarlo');
    expect(piezasPorPoner(a, [a, r(2, 'SECTOR 4', 250)], 1200)).toBe(700);
  });

  it('si el total ya se puso en otro estante, dice que se baje allá para no perder esta ubicación', () => {
    const a = r(1, 'SECTOR 2', 0);
    expect(avisoMismoLote(a, [a, r(2, 'SECTOR 4', 600)], 1200)?.texto)
      .toBe('Este lote ya tiene SECTOR 4: 600: ya está el total de Intelisis (600). Si aquí también hay, baja esa cantidad en SECTOR 4 y pon aquí la que hay');
  });
});
