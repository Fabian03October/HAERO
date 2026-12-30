// Lo que comparten las pantallas de Auditoría (cada una va en su propio archivo: juntas en uno, `ng build` no terminaba).
export const fechaHora = (f: string | null) => (f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }) : null);
export const dia = (f: string | null) => (f ? f.slice(0, 10).split('-').reverse().join('/') : null);
export const contadores = `.counters-row { display: flex; flex-wrap: wrap; gap: 18px; margin: 0 0 12px; font-size: 13px; color: #6f6c68; }
  .drill { margin: 8px 0; font-size: 13px; }`;

export interface ErroresQuimico { usuarioId: number; usuario: string; surtidos: number; errores: number; irregularidades: number; porcentaje: number; porTipo: Record<string, number>; alerta: boolean; porRevisar: number }
export const CATEGORIA: Record<string, string> = { ERROR: 'Error', IRREGULARIDAD: 'Irregularidad', REVISAR: 'Por revisar' };
export interface Caso { fecha: string; usuario: string; categoria: string; tipo: string; clave: string | null; lote: string | null; motivo: string | null; folio: string | null }
export interface Revision { resultado: string; nota: string | null; usuario: string; fecha: string }
export interface Alerta {
  gravedad: string; tipo: string; titulo: string; detalle: string; quien: string | null; clave: string | null; lote: string | null;
  folio: string | null; fecha: string | null; llave: string; revision: Revision | null;
}
export interface RevisionGuardada { titulo: string; detalle: string | null; resultado: string; nota: string | null; usuario: string; fecha: string }
export interface Persona { id: number; nombre: string; area: string }
/** AVISO = solo informa (lotes por caducar): no se cuenta como alerta por revisar. */
export const GRAVEDAD: Record<string, string> = { ALTA: 'Alta', MEDIA: 'Media', AVISO: 'Aviso' };
/** Lo caducado que no se ha terminado: sigue en existencia, sin acta, sin recibir en Almacén o sin documento firmado. */
export const CADUCADO_SIN_TERMINAR = ['CADUCADO_EXISTENCIA', 'SIN_ACTA', 'ACTA_SIN_RECIBIR', 'ACTA_SIN_FIRMA'];
/** El tipo de una alerta para agrupar ("Químico con muchos errores" y no "Juan tiene 6 errores"). */
export function nombreTipo(a: Alerta): string {
  return TIPO_ALERTA[a.tipo] ?? a.titulo;
}
export const TIPO_ALERTA: Record<string, string> = {
  ERRORES: 'Químico con muchos errores', CLAVE_DEVOLUCIONES: 'Clave con muchas devoluciones', CAMBIOS_FECHA: 'Muchos cambios de fecha',
  EXTRAVIOS: 'Extravíos repetidos', FUERA_TURNO: 'Surtidos fuera del turno', CONTEO_DIFERENCIA: 'Conteo que no cuadra', SIN_ENTRAR: 'No ha usado el sistema',
};
export function hace(dias: number): string {
  const d = new Date();
  d.setDate(d.getDate() - dias);
  return d.toLocaleDateString('en-CA');
}
