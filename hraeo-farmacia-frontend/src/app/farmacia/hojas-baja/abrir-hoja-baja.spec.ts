import { idDeFolioEntrega, parametroHoja } from './abrir-hoja-baja';

describe('idDeFolioEntrega', () => {
  it('saca el número de la entrega del folio', () => {
    expect(idDeFolioEntrega('E-000123')).toBe(123);
    expect(idDeFolioEntrega(null)).toBeNull();
    expect(idDeFolioEntrega('sin número')).toBeNull();
  });
});

describe('parametroHoja (imprimir varias hojas)', () => {
  it('hoja por paciente con su despacho, o por entregas', () => {
    expect(parametroHoja({ id: 1, central: 'CE-HQx', diaHoja: '2026-12-11', ingreso: 77, cierre: '2026-12-11T09:46:09' }))
      .toBe('p:CE-HQx|2026-12-11|77|2026-12-11T09:46:09');
    expect(parametroHoja({ id: 5, entregas: [5, 6] })).toBe('e:5,6');
    expect(parametroHoja({ id: 9 })).toBe('e:9');
  });
});
