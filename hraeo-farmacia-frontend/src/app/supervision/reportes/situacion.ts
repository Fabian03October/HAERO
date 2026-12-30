import { ConsumoFuente } from './auditoria-api';

export type Estado = 'DESABASTO' | 'RIESGO' | 'ABASTO' | 'SOBREABASTO' | 'SIN_CONSUMO';
export interface Situacion {
  dias: number;
  existencias: { clave: string; descripcion: string; fuente: string; area: string; piezas: number }[];
  consumo: ConsumoFuente[];
  faltas: { clave: string; descripcion: string; servicio: string; paciente: number; piezas: number }[];
}
export interface Filtros { servicio?: string; subarea?: string; fondo?: string; clave?: string }
export interface ClaveSituacion {
  clave: string; descripcion: string; estado: Estado; existencia: number; consumo: number;
  /** Para cuántos días alcanza lo que hay; null si no se consumió. */
  cubre: number | null;
  veces: number; pacientes: number; faltaron: number;
  /** Piezas que faltan para cubrir 30 días, y las que pasan de 6 meses. */
  paraRiesgo: number; deMas: number;
}

export const DIAS_RIESGO = 30;
export const DIAS_SOBREABASTO = 180;

/** Todas las de FONSABI juntas (SAEAC, SADMI, SAEPGC, SFAS…); también se puede elegir una sola. */
export const TODO_FONSABI = 'FONSABI (todas)';

/** La fuente como se muestra: "Compra del hospital" es lo que se paga con el Ramo. */
export function fondoDe(fuente: string): string {
  return fuente === 'Compra del hospital' ? 'Ramo (compra del hospital)' : fuente;
}

export function esDelFondo(fuente: string, fondo: string): boolean {
  return fondo === TODO_FONSABI ? fuente.toUpperCase().startsWith('FONSABI') : fondoDe(fuente) === fondo;
}

/**
 * Cómo está cada clave. Desabasto: le faltó a algún paciente en el periodo, o se usa y hoy no hay. Lo demás según para
 * cuántos días alcanza lo que hay hoy con lo que consumen TODOS los servicios (la existencia es la misma para todos).
 * Con servicio, solo las claves que ese servicio usó o le faltaron, y solo sus faltas.
 */
export function analizar(d: Situacion, f: Filtros): ClaveSituacion[] {
  type Suma = { descripcion: string; existencia: number; consumo: number; delServicio: number; veces: number; faltaron: number; pacientes: Set<number>; delFondo: boolean };
  const m = new Map<string, Suma>();
  const de = (clave: string, descripcion: string): Suma => {
    let s = m.get(clave);
    if (!s) m.set(clave, (s = { descripcion, existencia: 0, consumo: 0, delServicio: 0, veces: 0, faltaron: 0, pacientes: new Set(), delFondo: false }));
    return s;
  };
  const delFondo = (fuente: string) => !f.fondo || esDelFondo(fuente, f.fondo);
  const buscada = f.clave?.trim().toLowerCase() ?? '';
  const coincide = (x: { clave: string; descripcion: string }) => !buscada || x.clave.toLowerCase().includes(buscada) || (x.descripcion ?? '').toLowerCase().includes(buscada);

  for (const e of d.existencias) {
    if (!coincide(e) || !delFondo(e.fuente)) continue;
    const s = de(e.clave, e.descripcion);
    s.delFondo = true;
    if (!f.subarea || e.area === f.subarea) s.existencia += e.piezas;
  }
  for (const c of d.consumo) {
    if (!coincide(c) || !delFondo(c.fuente)) continue;
    const s = de(c.clave, c.descripcion);
    s.delFondo = true;
    s.consumo += c.piezas;
    if (c.area === f.servicio) s.delServicio += c.piezas;
  }
  for (const x of d.faltas) {
    if (!coincide(x) || (f.servicio && x.servicio !== f.servicio)) continue;
    // Lo que faltó no tiene lote: se cuenta en los fondos de los que esa clave ha tenido lotes.
    if (f.fondo && !m.get(x.clave)?.delFondo) continue;
    const s = de(x.clave, x.descripcion);
    s.veces++;
    s.faltaron += x.piezas;
    s.pacientes.add(x.paciente);
  }

  const lista: ClaveSituacion[] = [];
  for (const [clave, s] of m) {
    if (f.servicio && !s.delServicio && !s.veces) continue;
    // Clave que solo está en la otra subárea y no se usa: no es de esta consulta.
    if (!s.existencia && !s.consumo && !s.veces) continue;
    const alDia = s.consumo / d.dias;
    const cubre = alDia > 0 ? s.existencia / alDia : null;
    const estado: Estado = s.veces || (alDia > 0 && !s.existencia) ? 'DESABASTO' : cubre === null ? 'SIN_CONSUMO'
      : cubre < DIAS_RIESGO ? 'RIESGO' : cubre <= DIAS_SOBREABASTO ? 'ABASTO' : 'SOBREABASTO';
    lista.push({
      clave, descripcion: s.descripcion, estado, existencia: s.existencia, consumo: s.consumo, cubre: cubre === null ? null : Math.floor(cubre),
      veces: s.veces, pacientes: s.pacientes.size, faltaron: s.faltaron,
      paraRiesgo: Math.max(0, Math.ceil(alDia * DIAS_RIESGO - s.existencia)),
      deMas: alDia > 0 ? Math.max(0, Math.floor(s.existencia - alDia * DIAS_SOBREABASTO)) : s.existencia,
    });
  }
  return lista.sort((a, b) => a.clave.localeCompare(b.clave));
}

export const contar = (lista: ClaveSituacion[], estado: Estado) => lista.filter((c) => c.estado === estado).length;
