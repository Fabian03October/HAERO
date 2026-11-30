import { idDeFolioEntrega } from './abrir-hoja-baja';

describe('idDeFolioEntrega', () => {
  it('saca el número de la entrega del folio', () => {
    expect(idDeFolioEntrega('E-000123')).toBe(123);
    expect(idDeFolioEntrega(null)).toBeNull();
    expect(idDeFolioEntrega('sin número')).toBeNull();
  });
});
