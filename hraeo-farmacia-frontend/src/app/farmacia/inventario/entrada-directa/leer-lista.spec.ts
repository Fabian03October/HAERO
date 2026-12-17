import { leerLista, loteBase } from './entrada-directa';

describe('loteBase (lotes que se escribieron distinto)', () => {
  it('quita las siglas de fondo y carta canje', () => {
    expect(loteBase('W26M502 SAEAC')).toBe('W26M502');
    expect(loteBase('w26m502/SAEAC/SCC')).toBe('W26M502');
    expect(loteBase('W26M502')).toBe('W26M502');
    expect(loteBase('  ')).toBe('');
  });
});

describe('leerLista (pegar lista en Entrada directa)', () => {
  it('lee MM/AA como último día del mes, deja PENDIENTE sin estante y reporta renglones malos', () => {
    const { renglones, errores } = leerLista('010.000.2545.00 | r1135300 | 02/28 | 980\n010.000.4097.00\t60216\t2028-02-15\t168\t2-C\n# nota\nmal | renglón');
    expect(renglones).toEqual([
      { clave: '010.000.2545.00', lote: 'R1135300', caducidad: '2028-02-29', piezas: 980, codigo: null, ubicacion: 'PENDIENTE' },
      { clave: '010.000.4097.00', lote: '60216', caducidad: '2028-02-15', piezas: 168, codigo: null, ubicacion: '2-C' },
    ]);
    expect(errores.length).toBe(1);
  });
});
