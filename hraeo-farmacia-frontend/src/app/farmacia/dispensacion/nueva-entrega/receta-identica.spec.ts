import { recetaIdentica } from './receta-identica';

describe('recetaIdentica', () => {
  const previas = [
    { receta: '13', clave: 'PARACETAMOL' },
    { receta: '13', clave: 'OMEPRAZOL' },
    { receta: '9', clave: 'PARACETAMOL' },
  ];

  it('la receta 13 ya trae todas las claves: es idéntica', () => {
    expect(recetaIdentica(['PARACETAMOL', 'OMEPRAZOL'], previas)).toBe('13');
  });

  it('solo una clave repetida: no es idéntica (sale el aviso de "en parte")', () => {
    expect(recetaIdentica(['PARACETAMOL', 'METAMIZOL'], previas)).toBeNull();
  });

  it('sin claves no hay receta idéntica', () => {
    expect(recetaIdentica([], previas)).toBeNull();
  });
});
