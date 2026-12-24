import { Baja, LoteFarmacia } from '../../farmacia-api';

/**
 * Claves que se dan de baja como "stock de soluciones" (Rubi, 2026-12-23): cloruro de sodio al 0.9%, glucosa,
 * sodio con glucosa, Hartmann y agua inyectable. Van por clave y no por nombre, porque "solución inyectable" también
 * lo dicen los antibióticos y anestésicos. El sodio al 17.7% (5386) es concentrado y no va aquí.
 * Para agregar una solución basta con poner aquí los cuatro números de su clave.
 */
const CLAVES_SOLUCION = new Set([
  '3601', '3603', '3604', '3605', '3606', '3607', '3625', '3630', // glucosa
  '3608', '3609', '3610', '3626', '3627', '3633', '3634', // cloruro de sodio 0.9%
  '3611', '3612', '3613', // sodio con glucosa
  '3614', '3615', '3616', // Hartmann
  '3674', '3675', // agua inyectable
]);

export function esSolucion(clave: string): boolean {
  const partes = /^010\.000\.(\d{4})(\.|$)/.exec(clave.trim());
  return !!partes && CLAVES_SOLUCION.has(partes[1]);
}

export interface Solucion {
  clave: string;
  medicamento: string;
  piezas: number;
  /** Lotes que se pueden dar, del que caduca primero al último. */
  lotes: LoteFarmacia[];
}

/** Las soluciones con existencia, juntas por clave. Lo que caduca hoy o antes no cuenta: pasa solo a Caducados. */
export function agruparSoluciones(lotes: LoteFarmacia[], hoy: string): Solucion[] {
  const porClave = new Map<string, Solucion>();
  for (const l of lotes) {
    if (!esSolucion(l.clave) || l.piezas <= 0 || l.caducidad.slice(0, 10) <= hoy) continue;
    const s = porClave.get(l.clave) ?? { clave: l.clave, medicamento: l.medicamento, piezas: 0, lotes: [] };
    s.piezas += l.piezas;
    s.lotes.push(l);
    porClave.set(l.clave, s);
  }
  for (const s of porClave.values()) s.lotes.sort((a, b) => a.caducidad.localeCompare(b.caducidad) || a.id - b.id);
  return [...porClave.values()].sort((a, b) => a.clave.localeCompare(b.clave));
}

/** Reparte las piezas empezando por el lote que caduca primero; si no alcanza, sigue con el que le sigue. */
export function repartir(solucion: Solucion, piezas: number): { lote: LoteFarmacia; piezas: number }[] {
  const partes: { lote: LoteFarmacia; piezas: number }[] = [];
  let falta = piezas;
  for (const lote of solucion.lotes) {
    if (falta <= 0) break;
    const toma = Math.min(falta, lote.piezas);
    partes.push({ lote, piezas: toma });
    falta -= toma;
  }
  return partes;
}

/** Las bajas que se confirmaron junto con esta (misma persona, área y momento): van en una sola hoja. */
export function bajasJuntas(baja: Baja, historial: Baja[]): Baja[] {
  const momento = (b: Baja) => new Date(b.registradoEn ?? b.fecha).getTime();
  return historial
    .filter((b) => b.usuario === baja.usuario && b.detalle === baja.detalle && b.fecha.slice(0, 10) === baja.fecha.slice(0, 10)
      && Math.abs(momento(b) - momento(baja)) < 3000)
    .sort((a, b) => a.id - b.id);
}
