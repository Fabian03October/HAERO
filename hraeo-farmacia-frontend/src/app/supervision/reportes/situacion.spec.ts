import { Situacion, TODO_FONSABI, analizar, fondoDe } from './situacion';

const datos: Situacion = {
  dias: 30,
  existencias: [
    { clave: 'A', descripcion: 'Con faltas', fuente: 'Compra del hospital', area: 'FARMACIA', piezas: 500 },
    { clave: 'B', descripcion: 'Poco', fuente: 'FONSABI · SAEAC', area: 'FARMACIA', piezas: 10 },
    { clave: 'B', descripcion: 'Poco', fuente: 'Compra del hospital', area: 'ALMACEN', piezas: 80 },
    { clave: 'D', descripcion: 'De más', fuente: 'FONSABI · SADMI', area: 'FARMACIA', piezas: 1000 },
    { clave: 'E', descripcion: 'Nadie lo usa', fuente: 'Otra donación', area: 'ALMACEN', piezas: 5 },
  ],
  consumo: [
    { clave: 'A', descripcion: 'Con faltas', area: 'HOSPITALIZACION', fuente: 'Compra del hospital', piezas: 100, lotes: 1 },
    { clave: 'B', descripcion: 'Poco', area: 'HOSPITALIZACION', fuente: 'FONSABI · SAEAC', piezas: 20, lotes: 1 },
    { clave: 'B', descripcion: 'Poco', area: 'CONSULTA', fuente: 'Compra del hospital', piezas: 10, lotes: 1 },
    { clave: 'C', descripcion: 'Se acabó', area: 'QUIMIOTERAPIA', fuente: 'FONSABI · SAEAC', piezas: 30, lotes: 1 },
    { clave: 'D', descripcion: 'De más', area: 'CONSULTA', fuente: 'FONSABI · SADMI', piezas: 30, lotes: 1 },
  ],
  faltas: [
    { clave: 'A', descripcion: 'Con faltas', servicio: 'HOSPITALIZACION', paciente: 1, piezas: 4 },
    { clave: 'A', descripcion: 'Con faltas', servicio: 'HOSPITALIZACION', paciente: 1, piezas: 2 },
    { clave: 'A', descripcion: 'Con faltas', servicio: 'CONSULTA', paciente: 2, piezas: 1 },
  ],
};
const estados = (f = {}) => Object.fromEntries(analizar(datos, f).map((c) => [c.clave, c.estado]));

describe('análisis situacional', () => {
  it('clasifica por faltas, por lo que alcanza y por consumo', () => {
    expect(estados()).toEqual({ A: 'DESABASTO', B: 'ABASTO', C: 'DESABASTO', D: 'SOBREABASTO', E: 'SIN_CONSUMO' });
    const a = analizar(datos, {})[0];
    expect([a.veces, a.pacientes, a.faltaron]).toEqual([3, 2, 7]);
    expect(analizar(datos, { clave: 'de más' })[0].deMas).toBe(820);
  });

  it('por servicio: solo lo que usó o le faltó, con sus faltas', () => {
    expect(estados({ servicio: 'HOSPITALIZACION' })).toEqual({ A: 'DESABASTO', B: 'ABASTO' });
    expect(analizar(datos, { servicio: 'HOSPITALIZACION' })[0].pacientes).toBe(1);
    expect(estados({ servicio: 'QUIMIOTERAPIA' })).toEqual({ C: 'DESABASTO' });
  });

  it('por subárea y por fondo cuenta solo la existencia de ahí', () => {
    const b = analizar(datos, { subarea: 'FARMACIA', clave: 'B' })[0];
    expect([b.estado, b.existencia, b.cubre, b.paraRiesgo]).toEqual(['RIESGO', 10, 10, 20]);
    expect(estados({ fondo: TODO_FONSABI })).toEqual({ B: 'RIESGO', C: 'DESABASTO', D: 'SOBREABASTO' });
    expect(estados({ fondo: 'FONSABI · SADMI' })).toEqual({ D: 'SOBREABASTO' });
    expect(fondoDe('Compra del hospital')).toBe('Ramo (compra del hospital)');
    expect(fondoDe('Traspaso IMSS')).toBe('Traspaso IMSS');
  });
});
