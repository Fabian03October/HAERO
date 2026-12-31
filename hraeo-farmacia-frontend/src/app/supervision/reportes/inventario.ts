/** Un lote del inventario: Almacén en cajas y Farmacia en piezas, como los guarda SICOMED. */
export interface LoteInventario {
  clave: string; descripcion: string; completa: string | null; grupo: string | null; porCaja: number | null; lote: string; caducidad: string; fuente: string;
  cajasAlmacen: number; piezasFarmacia: number;
}
export type Ambito = 'GENERAL' | 'ALMACEN' | 'FARMACIA';
export type Unidad = 'PIEZAS' | 'CAJAS';
export interface FiltrosInventario { ambito: Ambito; unidad: Unidad; tipo: string; buscar: string }
export interface Renglon {
  clave: string; descripcion: string; completa: string; tipo: string; lote: string; caducidad: string; fuente: string; lotes: number;
  /** null = no se puede convertir porque no se sabe cuántas piezas trae la caja. */
  almacen: number | null; farmacia: number | null; total: number | null;
  /** Como los cuenta cada área, sin convertir: con esto sale el monto. */
  cajas: number; piezas: number;
}
/** Costo de Intelisis de una clave: por caja y por pieza; null = no lo tiene. */
export interface Costo { clave: string; caja: number | null; pieza: number | null }

export const CONTROLADO = 'Controlado';
export const SIN_TIPO = 'Sin clasificar en Intelisis';

/** Las claves 040 del cuadro básico son psicotrópicos y estupefacientes; lo demás, por su grupo terapéutico de Intelisis. */
export function tipoDe(l: Pick<LoteInventario, 'clave' | 'grupo'>): string {
  if (l.clave.startsWith('040')) return CONTROLADO;
  const g = l.grupo?.trim();
  if (!g || /^(FARMACIA GRATUITA|DIR\. DE OPERACIONES)$/i.test(g)) return SIN_TIPO;
  if (/^oncolog/i.test(g)) return 'Oncológico';
  if (/^enfermedades infecciosas/i.test(g)) return 'Antibióticos y antiinfecciosos';
  // "HEMATOLOGIA" y "Hematología", "Cardiologia" y "Cardiología": el mismo grupo escrito de dos formas.
  const llave = g.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
  return ({ hematologia: 'Hematología', cardiologia: 'Cardiología' } as Record<string, string>)[llave] ?? g;
}

const sumar = (a: number | null, b: number | null) => (a === null || b === null ? null : a + b);
const redondear = (n: number | null) => (n === null ? null : Math.round(n * 10) / 10);

/** Los renglones por clave o por lote, en la unidad que se pidió y solo con lo que tiene existencia en ese ámbito. */
export function armarInventario(lotes: LoteInventario[], f: FiltrosInventario, porLote: boolean): Renglon[] {
  const t = f.buscar.trim().toLowerCase();
  const m = new Map<string, Renglon>();
  for (const l of lotes) {
    const cajas = f.ambito === 'FARMACIA' ? 0 : l.cajasAlmacen;
    const piezas = f.ambito === 'ALMACEN' ? 0 : l.piezasFarmacia;
    if (!cajas && !piezas) continue;
    const tipo = tipoDe(l);
    if (f.tipo && tipo !== f.tipo) continue;
    if (t && !`${l.clave} ${l.descripcion} ${porLote ? l.lote : ''}`.toLowerCase().includes(t)) continue;
    const almacen = !cajas ? 0 : f.unidad === 'CAJAS' ? cajas : l.porCaja ? cajas * l.porCaja : null;
    const farmacia = !piezas ? 0 : f.unidad === 'PIEZAS' ? piezas : l.porCaja ? piezas / l.porCaja : null;
    const llave = porLote ? `${l.clave}|${l.lote}` : l.clave;
    const r = m.get(llave);
    if (!r) {
      m.set(llave, { clave: l.clave, descripcion: l.descripcion, completa: l.completa || l.descripcion, tipo, lote: l.lote, caducidad: l.caducidad, fuente: l.fuente, lotes: 1, almacen, farmacia, total: sumar(almacen, farmacia), cajas, piezas });
      continue;
    }
    r.lotes++;
    r.cajas += cajas;
    r.piezas += piezas;
    r.almacen = sumar(r.almacen, almacen);
    r.farmacia = sumar(r.farmacia, farmacia);
    r.total = sumar(r.almacen, r.farmacia);
  }
  return [...m.values()].map((r) => ({ ...r, almacen: redondear(r.almacen), farmacia: redondear(r.farmacia), total: redondear(r.total) }))
    .sort((a, b) => a.clave.localeCompare(b.clave) || a.caducidad.localeCompare(b.caducidad));
}

/** Lo que vale el renglón en pesos: cajas por su costo más piezas por el suyo; null si falta el costo de lo que hay (en 0 también falta). */
export function montoDe(r: Pick<Renglon, 'cajas' | 'piezas'>, c: Costo | undefined): number | null {
  if ((r.cajas && !c?.caja) || (r.piezas && !c?.pieza)) return null;
  return Math.round((r.cajas * (c?.caja ?? 0) + r.piezas * (c?.pieza ?? 0)) * 100) / 100;
}

export interface Estimado { clave: string; descripcion: string; tipo: string; hoy: number; porDia: number; seCaduca: number; quedarian: number; seAcaba: string | null }

/**
 * Cuánto quedaría de cada clave ese día si se sigue consumiendo igual y no llega nada: lo de hoy (Almacén y Farmacia, en piezas) menos el
 * consumo diario; un lote no cuenta si caduca antes. Es un cálculo parejo: no sabe de pedidos, temporadas ni cambios de receta.
 */
export function estimar(lotes: LoteInventario[], consumoPorDia: Map<string, number>, hoy: string, fecha: string, f: Pick<FiltrosInventario, 'tipo' | 'buscar'>): Estimado[] {
  const dias = Math.round((Date.parse(fecha) - Date.parse(hoy)) / 86400000);
  const filtros: FiltrosInventario = { ...f, ambito: 'GENERAL', unidad: 'PIEZAS' };
  const vigentes = new Map(armarInventario(lotes.filter((l) => l.caducidad >= fecha), filtros, false).map((r) => [r.clave, r.total ?? 0]));
  return armarInventario(lotes, filtros, false).filter((r) => r.total !== null).map((r) => {
    const porDia = consumoPorDia.get(r.clave) ?? 0;
    const hayHoy = r.total!;
    const vence = hayHoy - (vigentes.get(r.clave) ?? 0);
    // Primero sale lo que caduca antes: solo se pierde lo que no alcanza a consumirse.
    const seCaduca = Math.max(0, Math.round(vence - porDia * dias));
    const quedarian = Math.max(0, Math.round(hayHoy - porDia * dias - seCaduca));
    const alcanza = porDia > 0 ? Math.floor(hayHoy / porDia) : null;
    return { clave: r.clave, descripcion: r.descripcion, tipo: r.tipo, hoy: hayHoy, porDia: porDia >= 1 ? Math.round(porDia * 10) / 10 : Math.ceil(porDia * 100) / 100, seCaduca, quedarian,
      seAcaba: alcanza !== null && alcanza <= dias ? new Date(Date.parse(hoy) + alcanza * 86400000).toISOString().slice(0, 10) : null };
  });
}
