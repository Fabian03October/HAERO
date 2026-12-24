import { Baja, LoteFarmacia } from '../../farmacia-api';
import { agruparSoluciones, bajasJuntas, esSolucion, repartir } from './soluciones';

const lote = (id: number, clave: string, caducidad: string, piezas: number) =>
  ({ id, clave, medicamento: 'M', lote: `L${id}`, caducidad, piezas }) as LoteFarmacia;

describe('stock de soluciones', () => {
  it('reconoce las soluciones por su clave, no los medicamentos en solución ni el sodio concentrado', () => {
    for (const c of ['010.000.3608.00', '010.000.3601.00', '010.000.3616.00', '010.000.3674.00', '010.000.3606.01']) expect(esSolucion(c)).toBe(true);
    for (const c of ['010.000.5386.00', '010.000.4259.00', '010.000.1311.00', '010.000.2306.00', '3608']) expect(esSolucion(c)).toBe(false);
  });

  it('junta los lotes por clave, primero el que caduca antes, y deja fuera lo caducado', () => {
    const lista = agruparSoluciones([
      lote(1, '010.000.3608.00', '2028-01-31', 100), lote(2, '010.000.3608.00', '2027-03-31', 10),
      lote(3, '010.000.3608.00', '2026-12-23', 50), lote(4, '010.000.4259.00', '2028-01-31', 5),
    ], '2026-12-23');
    expect(lista.length).toBe(1);
    expect(lista[0].piezas).toBe(110);
    expect(lista[0].lotes.map((l) => l.id)).toEqual([2, 1]);
  });

  it('para reimprimir junta solo lo que se confirmó en la misma baja', () => {
    const baja = (id: number, detalle: string, hora: string) =>
      ({ id, detalle, usuario: 'Ana', fecha: `2026-12-23T${hora}`, registradoEn: `2026-12-23T${hora}` }) as Baja;
    const lista = [baja(4, 'Quimioterapia', '10:05:00'), baja(3, 'Urgencias', '10:00:00.2'), baja(2, 'Quimioterapia', '10:00:00.3'), baja(1, 'Quimioterapia', '10:00:00.1')];
    expect(bajasJuntas(lista[2], lista).map((b) => b.id)).toEqual([1, 2]);
  });

  it('toma del lote que caduca primero y sigue con el siguiente si no alcanza', () => {
    const [s] = agruparSoluciones([lote(1, '010.000.3608.00', '2028-01-31', 100), lote(2, '010.000.3608.00', '2027-03-31', 10)], '2026-12-23');
    expect(repartir(s, 10).map((p) => [p.lote.id, p.piezas])).toEqual([[2, 10]]);
    expect(repartir(s, 35).map((p) => [p.lote.id, p.piezas])).toEqual([[2, 10], [1, 25]]);
  });
});
