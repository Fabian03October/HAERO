import { FiltrosInventario, LoteInventario, armarInventario, tipoDe } from './inventario';

const lote = (clave: string, l: string, cajas: number, piezas: number, porCaja: number | null = 10, grupo: string | null = null): LoteInventario =>
  ({ clave, descripcion: `Med ${clave}`, grupo, porCaja, lote: l, caducidad: '2027-01-31', fuente: 'FONSABI', cajasAlmacen: cajas, piezasFarmacia: piezas });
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
});
