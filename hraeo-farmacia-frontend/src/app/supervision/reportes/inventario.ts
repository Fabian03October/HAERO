/** Un lote del inventario: Almacén en cajas y Farmacia en piezas, como los guarda SICOMED. */
export interface LoteInventario {
  clave: string; descripcion: string; grupo: string | null; porCaja: number | null; lote: string; caducidad: string; fuente: string;
  cajasAlmacen: number; piezasFarmacia: number;
}
export type Ambito = 'GENERAL' | 'ALMACEN' | 'FARMACIA';
export type Unidad = 'PIEZAS' | 'CAJAS';
export interface FiltrosInventario { ambito: Ambito; unidad: Unidad; tipo: string; buscar: string }
export interface Renglon {
  clave: string; descripcion: string; tipo: string; lote: string; caducidad: string; fuente: string; lotes: number;
  /** null = no se puede convertir porque no se sabe cuántas piezas trae la caja. */
  almacen: number | null; farmacia: number | null; total: number | null;
}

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
      m.set(llave, { clave: l.clave, descripcion: l.descripcion, tipo, lote: l.lote, caducidad: l.caducidad, fuente: l.fuente, lotes: 1, almacen, farmacia, total: sumar(almacen, farmacia) });
      continue;
    }
    r.lotes++;
    r.almacen = sumar(r.almacen, almacen);
    r.farmacia = sumar(r.farmacia, farmacia);
    r.total = sumar(r.almacen, r.farmacia);
  }
  return [...m.values()].map((r) => ({ ...r, almacen: redondear(r.almacen), farmacia: redondear(r.farmacia), total: redondear(r.total) }))
    .sort((a, b) => a.clave.localeCompare(b.clave) || a.caducidad.localeCompare(b.caducidad));
}
