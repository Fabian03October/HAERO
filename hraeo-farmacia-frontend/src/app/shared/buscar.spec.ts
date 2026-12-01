import { coincide } from './buscar';

describe('coincide', () => {
  it('encuentra al paciente en cualquier orden, sin acentos y con menos palabras', () => {
    const q = 'fabian jimenez castillejos';
    expect(coincide('JIMENEZ CASTILLEJOS FABIAN', q, 'JIMENEZ CASTILLEJOS FABIAN')).toBe(true);
    expect(coincide('CAMA 12 JIMÉNEZ FABIAN 1234', q, 'JIMÉNEZ FABIAN')).toBe(true);
    expect(coincide('CAMA 12 FABIAN 1234', q, 'FABIAN')).toBe(false);
    expect(coincide('CAMA 12 FABIAN LOPEZ', q, 'FABIAN LOPEZ')).toBe(false);
    expect(coincide('CAMA 12 FABIAN JIMENEZ CASTILLEJOS', 'cama 12')).toBe(true);
  });
});

import { coincideClave, resolverClave } from './buscar';

describe('coincideClave', () => {
  it('encuentra la clave con unos números, con o sin puntos', () => {
    expect(coincideClave('010.000.1937.00', '1937')).toBe(true);
    expect(coincideClave('010.000.1937.00', '193700')).toBe(true);
    expect(coincideClave('010.000.5721.01', '5721.01')).toBe(true);
    expect(coincideClave('010.000.0104.00', '1937')).toBe(false);
    expect(resolverClave('1937', ['010.000.1937.00', '010.000.0104.00'])).toBe('010.000.1937.00');
    expect(resolverClave('5721', ['010.000.5721.00', '010.000.5721.01'])).toBeNull();
  });
});
