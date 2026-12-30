import { armarBarras, sumarPor } from './grafica-barras';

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
});
