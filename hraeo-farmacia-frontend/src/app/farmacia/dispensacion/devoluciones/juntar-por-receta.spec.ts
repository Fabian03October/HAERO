import { juntarPorReceta } from './devoluciones';
import { EntregaEncontrada } from '../../farmacia-api';

describe('juntarPorReceta', () => {
  it('junta las entregas de la misma receta y día; cada partida recuerda su entrega', () => {
    const e = (id: number, receta: string, fecha: string) =>
      ({ id, folio: `E-${id}`, receta, expediente: '1', paciente: 'P', fecha, despachador: 'D',
         partidas: [{ partidaId: id * 10, clave: 'C', medicamento: 'M', lote: 'L', caducidad: '2028-01-01', entregada: 1, devuelta: 0 }] }) as EntregaEncontrada;
    const juntas = juntarPorReceta([e(33, 'HOSP-1', '2026-12-01T12:11'), e(32, 'HOSP-1', '2026-12-01T12:10'), e(5, 'R9', '2026-12-01T09:00')]);
    expect(juntas.length).toBe(2);
    expect(juntas[0].folio).toBe('E-33, E-32');
    expect(juntas[0].partidas.map((p) => (p as { entregaId?: number }).entregaId)).toEqual([33, 32]);
  });
});
