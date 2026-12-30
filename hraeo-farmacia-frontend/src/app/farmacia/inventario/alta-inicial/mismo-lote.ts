import type { RenglonConteo } from '../../farmacia-api';

type Renglon = Pick<RenglonConteo, 'id' | 'clave' | 'lote' | 'ubicacion' | 'cantidad' | 'piezasPorCaja'>;

export const llaveLote = (r: Pick<Renglon, 'clave' | 'lote'>): string => `${r.clave}|${r.lote}`.toUpperCase();

const redondear = (n: number) => Math.round(n * 10) / 10;

/**
 * El mismo lote puede estar en varios estantes y las cantidades (cajas) se suman: avisa en cuáles está, cuánto tienen
 * ya y, si se sabe el total de Intelisis (en piezas), cuánto falta aquí para completarlo.
 */
export function avisoMismoLote(r: Renglon, delLote: Renglon[], totalIntelisis?: number | null): { texto: string; conCantidad: boolean } | null {
  const otros = delLote.filter((o) => o.id !== r.id);
  if (!otros.length) return null;
  const estante = (o: Renglon) => o.ubicacion || 'Sin estante';
  const conCantidad = otros.filter((o) => (o.cantidad ?? 0) > 0);
  if (!conCantidad.length) return { texto: `Este lote también está en ${otros.map(estante).join(', ')}`, conCantidad: false };
  const donde = conCantidad.map((o) => `${estante(o)}: ${o.cantidad}`).join(', ');
  if (totalIntelisis == null) return { texto: `Este lote ya tiene cantidad en ${donde}. No la repitas, se suman`, conCantidad: true };
  const porCaja = r.piezasPorCaja || 1;
  const total = redondear(totalIntelisis / porCaja);
  const puestas = conCantidad.reduce((suma, o) => suma + (o.cantidad ?? 0), 0);
  const faltan = redondear(Math.max(0, total - puestas));
  if (faltan > 0) {
    return { texto: `Este lote ya tiene ${donde}. Intelisis: ${total} en total, faltan ${faltan} aquí para completarlo`, conCantidad: true };
  }
  return { texto: `Este lote ya tiene ${donde}: ya está el total de Intelisis (${total}). Si aquí también hay, baja esa cantidad en ${conCantidad.map(estante).join(', ')} y pon aquí la que hay`, conCantidad: true };
}

/** Piezas que faltan por poner: las de Intelisis menos las cajas ya puestas en los otros estantes. */
export function piezasPorPoner(r: Renglon, delLote: Renglon[], totalIntelisis: number): number {
  const cajas = delLote.filter((o) => o.id !== r.id).reduce((suma, o) => suma + (o.cantidad ?? 0), 0);
  return Math.max(0, totalIntelisis - cajas * (r.piezasPorCaja || 1));
}
