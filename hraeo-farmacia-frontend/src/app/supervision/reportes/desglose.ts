import { AREAS_ENTREGA } from './auditoria-api';
import { Columna, Fila } from './tabla-reporte';

export interface Partida {
  fecha: string; area: string; receta: string; paciente: string; expediente: string; clave: string; descripcion: string; lote: string; fuente: string; piezas: number;
}
export type Dimension = 'paciente' | 'receta' | 'clave' | 'lote' | 'fuente' | 'area' | 'dia';
export const DIMENSIONES: [Dimension, string][] = [
  ['paciente', 'Paciente'], ['receta', 'Receta'], ['clave', 'Clave'], ['lote', 'Lote'], ['fuente', 'Fuente'], ['area', 'Servicio'], ['dia', 'Día'],
];
const COLUMNAS: Record<Dimension, Columna[]> = {
  dia: [{ id: 'dia', titulo: 'Día' }],
  paciente: [{ id: 'paciente', titulo: 'Paciente' }, { id: 'expediente', titulo: 'Expediente' }],
  receta: [{ id: 'receta', titulo: 'Receta' }],
  clave: [{ id: 'clave', titulo: 'Clave' }, { id: 'descripcion', titulo: 'Medicamento' }],
  lote: [{ id: 'lote', titulo: 'Lote' }],
  fuente: [{ id: 'fuente', titulo: 'Fuente' }],
  area: [{ id: 'area', titulo: 'Servicio' }],
};
const ORDEN: Dimension[] = ['dia', 'paciente', 'receta', 'clave', 'lote', 'fuente', 'area'];

const valor = (p: Partida, d: Dimension): string =>
  d === 'dia' ? p.fecha.slice(0, 10) : d === 'paciente' ? p.expediente || p.paciente : d === 'lote' ? `${p.clave}|${p.lote}` : p[d];

/** Lo entregado sumado por lo que se eligió. Lo que no se elige no parte los renglones: solo dice cuántos distintos hubo. */
export function desglosar(partidas: Partida[], por: Dimension[]): Fila[] {
  const dims = ORDEN.filter((d) => por.includes(d));
  const m = new Map<string, { fila: Fila; piezas: number; pacientes: Set<string>; recetas: Set<string>; claves: Set<string> }>();
  for (const p of partidas) {
    const llave = dims.map((d) => valor(p, d)).join('|');
    let g = m.get(llave);
    if (!g) {
      const fila: Fila = {};
      for (const d of dims) {
        if (d === 'dia') Object.assign(fila, { orden: p.fecha.slice(0, 10), dia: p.fecha.slice(0, 10).split('-').reverse().join('/') });
        else if (d === 'paciente') Object.assign(fila, { paciente: p.paciente, expediente: p.expediente });
        else if (d === 'clave') Object.assign(fila, { clave: p.clave, descripcion: p.descripcion });
        else if (d === 'area') fila['area'] = AREAS_ENTREGA[p.area] ?? p.area;
        else fila[d] = p[d];
      }
      m.set(llave, (g = { fila, piezas: 0, pacientes: new Set(), recetas: new Set(), claves: new Set() }));
    }
    g.piezas += p.piezas;
    g.pacientes.add(p.expediente || p.paciente);
    g.recetas.add(p.receta);
    g.claves.add(p.clave);
  }
  const primera = dims[0] === 'dia' ? 'orden' : dims[0];
  return [...m.values()].map((g): Fila => ({ ...g.fila, piezas: g.piezas, pacientes: g.pacientes.size, recetas: g.recetas.size, claves: g.claves.size }))
    .sort((a, b) => String(a[primera] ?? '').localeCompare(String(b[primera] ?? '')) || Number(b['piezas']) - Number(a['piezas']));
}

export function columnasDesglose(por: Dimension[]): Columna[] {
  return [
    ...ORDEN.filter((d) => por.includes(d)).flatMap((d) => COLUMNAS[d]),
    ...(por.includes('paciente') ? [] : [{ id: 'pacientes', titulo: 'Pacientes' }]),
    ...(por.includes('receta') ? [] : [{ id: 'recetas', titulo: 'Recetas' }]),
    ...(por.includes('clave') ? [] : [{ id: 'claves', titulo: 'Claves' }]),
    { id: 'piezas', titulo: 'Piezas', numero: true },
  ];
}
