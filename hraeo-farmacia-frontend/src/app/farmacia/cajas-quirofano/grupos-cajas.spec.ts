import { agruparCajas, grupoDeCaja } from './cajas-quirofano';

describe('grupos de cajas de quirófano', () => {
  it('reconoce el grupo por el servicio o el nombre', () => {
    expect(grupoDeCaja({ nombre: 'CAJA-002', servicio: 'Anestesiología / Dentro de quirófano' })).toBe('Quirófano');
    expect(grupoDeCaja({ nombre: 'Hemodinamia', servicio: 'Anestesiología' })).toBe('Hemodinamia');
    expect(grupoDeCaja({ nombre: 'Endoscopia', servicio: 'Anestesiología / Endoscopias e imagen' })).toBe('Endoscopia');
    expect(grupoDeCaja({ nombre: 'Imagen', servicio: 'Imagen' })).toBe('Imagen');
  });

  it('ordena Quirófano (con sus salas en orden), Hemodinamia, Endoscopia e Imagen', () => {
    const cajas = [
      { nombre: 'Imagen', servicio: 'Imagen' },
      { nombre: 'Quirófano · Sala 10', servicio: 'Quirófano' },
      { nombre: 'Hemodinamia', servicio: 'Hemodinamia' },
      { nombre: 'Quirófano · Sala 2', servicio: 'Quirófano' },
      { nombre: 'Endoscopia', servicio: 'Endoscopia' },
      { nombre: 'Quirófano · Sala 1', servicio: 'Quirófano' },
    ];
    const grupos = agruparCajas(cajas);
    expect(grupos.map((g) => g.grupo)).toEqual(['Quirófano', 'Hemodinamia', 'Endoscopia', 'Imagen']);
    expect(grupos[0].cajas.map((c) => c.nombre)).toEqual(['Quirófano · Sala 1', 'Quirófano · Sala 2', 'Quirófano · Sala 10']);
  });
});
