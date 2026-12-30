import { GRIS, armarBarras, armarDona, sumarPor } from './grafica-barras';

describe('gráfica de barras', () => {
  it('suma por etiqueta y cuenta cuando no hay valor', () => {
    const d = [{ a: 'X', n: 2 }, { a: 'X', n: 3 }, { a: null, n: 1 }];
    expect(sumarPor(d, (x) => x.a, (x) => x.n)).toEqual([{ etiqueta: 'X', valor: 5 }, { etiqueta: 'Sin dato', valor: 1 }]);
    expect(sumarPor(d, (x) => x.a)[0]['valor']).toBe(2);
  });

  it('ordena de mayor a menor, quita lo que está en cero o negativo y deja 10', () => {
    const filas = Array.from({ length: 12 }, (_, i) => ({ c: `K${i}`, si: i + 1, no: i === 11 ? 12 : 0 }));
    const r = armarBarras([...filas, { c: 'cero', si: 0, no: -4 }], [{ id: 'si', titulo: 'Sí' }, { id: 'no', titulo: 'No' }], 'c', '');
    expect(r.de).toBe(12);
    expect(r.barras.length).toBe(10);
    expect(r.barras[0].etiqueta).toBe('K11');
    expect(r.barras[0].partes.map((p) => [p.ancho, p.porcentaje])).toEqual([[50, 50], [50, 50]]);
  });

  it('dona: los porcentajes suman 100, junta lo que no cabe y con varias series parte por serie', () => {
    const filas = Array.from({ length: 8 }, (_, i) => ({ c: `K${i}`, valor: 8 - i }));
    const d = armarDona(filas, [{ id: 'valor', titulo: 'Total' }], 'c', '');
    expect(d.total).toBe(36);
    expect(d.partes.map((p) => p.etiqueta)).toEqual(['K0', 'K1', 'K2', 'K3', 'K4', 'Otras (3)']);
    expect(d.partes[5]).toMatchObject({ valor: 6, color: GRIS, fila: null });
    expect(d.partes.reduce((t, p) => t + p.porcentaje, 0)).toBeCloseTo(100);
    const s = armarDona([{ a: 1, b: 0 }, { a: 2, b: 1 }], [{ id: 'a', titulo: 'A' }, { id: 'b', titulo: 'B' }, { id: 'z', titulo: 'Z' }], 'c', '');
    expect(s.partes.map((p) => [p.etiqueta, p.valor])).toEqual([['A', 3], ['B', 1]]);
  });
});
