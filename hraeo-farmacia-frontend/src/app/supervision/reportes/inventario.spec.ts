import { FiltrosInventario, LoteInventario, armarInventario, estimar, montoDe, tipoDe } from './inventario';

const lote = (clave: string, l: string, cajas: number, piezas: number, porCaja: number | null = 10, grupo: string | null = null): LoteInventario =>
  ({ clave, descripcion: `Med ${clave}`, completa: null, grupo, porCaja, lote: l, caducidad: '2027-01-31', fuente: 'FONSABI', cajasAlmacen: cajas, piezasFarmacia: piezas });
const f = (x: Partial<FiltrosInventario> = {}): FiltrosInventario => ({ ambito: 'GENERAL', unidad: 'PIEZAS', tipo: '', buscar: '', ...x });
const datos = [lote('010.1', 'A', 2, 5), lote('010.1', 'B', 0, 7), lote('010.2', 'C', 3, 0, null), lote('040.1', 'D', 0, 4)];
const totales = (x: Partial<FiltrosInventario> = {}, porLote = false) => armarInventario(datos, f(x), porLote).map((r) => [porLote ? r.lote : r.clave, r.total]);

describe('inventario', () => {
  it('suma Almacén y Farmacia en piezas o en cajas; sin piezas por caja no inventa el total', () => {
    expect(totales()).toEqual([['010.1', 32], ['010.2', null], ['040.1', 4]]);
    expect(totales({ unidad: 'CAJAS' })).toEqual([['010.1', 3.2], ['010.2', 3], ['040.1', 0.4]]);
  });

  it('por área solo cuenta lo de ahí', () => {
    expect(totales({ ambito: 'ALMACEN', unidad: 'CAJAS' })).toEqual([['010.1', 2], ['010.2', 3]]);
    expect(totales({ ambito: 'FARMACIA' })).toEqual([['010.1', 12], ['040.1', 4]]);
  });

  it('desglosa por lote y filtra por tipo y por texto', () => {
    expect(totales({ buscar: '010.1' }, true)).toEqual([['A', 25], ['B', 7]]);
    expect(totales({ tipo: 'Controlado' })).toEqual([['040.1', 4]]);
    expect(tipoDe({ clave: '010', grupo: 'HEMATOLOGIA' })).toBe('Hematología');
    expect(tipoDe({ clave: '010', grupo: 'FARMACIA GRATUITA' })).toBe('Sin clasificar en Intelisis');
  });

  it('el monto suma cajas y piezas con su costo, aunque falten piezas por caja, y sin costo no inventa', () => {
    const [a, , c] = armarInventario(datos, f(), true);
    expect(montoDe(a, { clave: '010.1', caja: 100.5, pieza: 10.05 })).toBe(251.25);
    expect(montoDe(c, { clave: '010.2', caja: 7, pieza: null })).toBe(21);
    expect(montoDe(a, { clave: '010.1', caja: 100, pieza: null })).toBeNull();
    expect(montoDe(a, undefined)).toBeNull();
  });

  it('estima lo que quedaría y qué día se acaba, sin contar lo que caduca antes', () => {
    const l = [lote('A', '1', 0, 100), lote('B', '2', 0, 10), { ...lote('C', '3', 0, 50), caducidad: '2027-01-10' }, lote('C', '4', 0, 20)];
    const e = estimar(l, new Map([['A', 2], ['B', 1], ['C', 1]]), '2026-12-30', '2027-01-29', { tipo: '', buscar: '' });
    expect(e.map((x) => [x.clave, x.quedarian, x.seCaduca, x.seAcaba])).toEqual([['A', 40, 0, null], ['B', 0, 0, '2027-01-09'], ['C', 20, 20, null]]);
  });
});
