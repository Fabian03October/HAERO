import { describe, expect, it } from 'vitest';
import { armarDespacho } from './comprobante-salidas';
import type { MovimientoSalida } from '../../solicitudes-almacen';

describe('documentos al terminar un despacho', () => {
  it('comprobante (con jefe en turno y sello) y vale van en el mismo PDF', () => {
    const salida: MovimientoSalida = {
      id: 1, tipo: 'FARMACIA', fecha: '2026-11-29T10:00:00', usuario: 'Despachador Almacén', folio: 'SOL-0001', solicitudId: 1,
      clave: '010.000.0104.00', nombreGenerico: 'PARACETAMOL', lote: 'L1', caducidad: '2027-06-30', ubicacion: 'R1-A', cajas: 3,
      solicitadoPor: 'Farmacia', fechaSolicitud: '2026-11-29T09:00:00', cantidadSolicitada: 3, pedidoId: 7,
    };
    // Otra clave del mismo pedido: debe ir en el MISMO comprobante, no en otro.
    const otra: MovimientoSalida = { ...salida, id: 2, solicitudId: 2, folio: 'SOL-0002', clave: '010.000.5187.00', nombreGenerico: 'OMEPRAZOL', lote: 'L9' };
    const doc = armarDespacho([salida, otra], [salida, otra], {
      folio: 'PED-0007',
      datos: {
        pedidoId: 7, solicitadoPor: 'Farmacia', fechaPedido: '2026-11-29T09:00:00', noSurtido: [],
        entregado: [{ clave: salida.clave, medicamento: salida.nombreGenerico, lote: 'L1', caducidad: '2027-06-30', ubicacion: 'R1-A',
          cajas: 3, despacho: 'Despachador Almacén', fecha: salida.fecha, cajasPorPaquete: null }],
      },
    }, 'Despachador Almacén');

    expect(doc.getNumberOfPages()).toBe(2);
    const notas = JSON.stringify((doc as unknown as { __excel: unknown[] }).__excel);
    expect(notas).toContain('Comprobante de salida de Almacén');
    expect(notas).toContain('Jefe en turno · Almacén');
    expect(notas).toContain('Sello de Almacén');
    expect(notas).toContain('Vale de despacho de pedido');
    expect(notas).toContain('PARACETAMOL');
    expect(notas).toContain('OMEPRAZOL');
    expect(notas.match(/Comprobante de salida de Almac/g)?.length).toBe(1);
  });
});
