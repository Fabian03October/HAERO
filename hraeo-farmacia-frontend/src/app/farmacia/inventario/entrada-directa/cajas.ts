/**
 * Cuántas cajas son las piezas: "4" si son cajas completas, "2 + 5 pz" si sobran piezas sueltas y "—" si en el
 * catálogo no se sabe cuántas piezas trae la caja (o trae una sola).
 */
export function cajasDe(piezas: number, piezasPorCaja: number | null | undefined): string {
  if (!piezasPorCaja || piezasPorCaja <= 1) return '—';
  const cajas = Math.floor(piezas / piezasPorCaja);
  const sueltas = piezas % piezasPorCaja;
  if (!sueltas) return String(cajas);
  return cajas ? `${cajas} + ${sueltas} pz` : `${sueltas} pz`;
}

/** Lo mismo para leer en pantalla: "1 caja", "4 cajas", "2 cajas + 5 pz"; vacío si no se sabe. */
export function cajasTexto(piezas: number, piezasPorCaja: number | null | undefined): string {
  if (!piezasPorCaja || piezasPorCaja <= 1) return '';
  const cajas = Math.floor(piezas / piezasPorCaja);
  const sueltas = piezas % piezasPorCaja;
  const enCajas = cajas ? `${cajas} ${cajas === 1 ? 'caja' : 'cajas'}` : '';
  return sueltas ? (enCajas ? `${enCajas} + ${sueltas} pz` : `${sueltas} pz sueltas`) : enCajas;
}
