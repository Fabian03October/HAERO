import { armarReporteInventario } from './reporte-inventario';

describe('reporte de inventario', () => {
  it('arma el PDF con resumen, detalle y firmas', async () => {
    const pdf = await armarReporteInventario({ area: 'FARMACIA', generado: '2026-12-03T15:00:00', cerrado: true, contaron: ['Ana', 'Luis'],
      renglones: [{ estante: 'A1', clave: '010.000.0104.00', descripcion: 'Paracetamol', lote: 'L1', caducidad: '2028-01-31', cantidad: 10,
        contadoPor: 'Ana', fuente: 'FONSABI · SAEAC', precio: 1.5, importe: 15 }] });
    expect(pdf.size).toBeGreaterThan(1000);
  });
});
