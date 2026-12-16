import { Devolucion } from '../../farmacia-api';

// Una devolución completa (lo que se registró de una vez), con todas sus partidas.
export interface DevolucionAgrupada {
  llave: string;
  fecha: string;
  folioEntrega: string;
  receta: string | null;
  paciente: string;
  expediente: string | null;
  motivo: string | null;
  registro: string | null;
  fechaEntrega: string | null;
  entrego: string | null;
  estadoReceta: string | null;
  enResumen: 'RESTA' | 'DEVOLUCION';
  diaResumen: string;
  piezas: number;
  danadas: number;
  partidas: Devolucion[];
}

/** Junta las partidas que el servidor manda sueltas en sus devoluciones, de la más reciente a la más antigua. */
export function agruparDevoluciones(lista: Devolucion[]): DevolucionAgrupada[] {
  const grupos = new Map<string, DevolucionAgrupada>();
  for (const d of lista) {
    const llave = d.devolucionId != null ? String(d.devolucionId) : `${d.folioEntrega}|${d.fecha}`;
    let g = grupos.get(llave);
    if (!g) {
      g = {
        llave, fecha: d.fecha, folioEntrega: d.folioEntrega, receta: d.receta ?? null, paciente: d.paciente,
        expediente: d.expediente, motivo: d.motivo ?? null, registro: d.registro ?? null, fechaEntrega: d.fechaEntrega ?? null,
        entrego: d.entrego ?? null, estadoReceta: d.estadoReceta ?? null, enResumen: d.enResumen, diaResumen: d.diaResumen,
        piezas: 0, danadas: 0, partidas: [],
      };
      grupos.set(llave, g);
    }
    g.partidas.push(d);
    g.piezas += d.piezas;
    if (d.danado) g.danadas += d.piezas;
  }
  return [...grupos.values()].sort((a, b) => b.fecha.localeCompare(a.fecha));
}

/** dd/MM/yyyy HH:mm de una fecha del servidor (yyyy-MM-ddTHH:mm…). */
export function fechaHora(valor: string | null | undefined): string {
  if (!valor) return '—';
  const [a, m, d] = valor.slice(0, 10).split('-');
  const hora = valor.slice(11, 16);
  return `${d}/${m}/${a}${hora ? ' ' + hora : ''}`;
}

export function comoSeComprobo(v: string | null | undefined): string {
  return v === 'ESCANEO' ? 'Por escaneo' : v === 'MANUAL' ? 'Revisado a mano' : v === 'CARRITO' ? 'Del carrito' : '—';
}
