import { inject } from '@angular/core';
import { CanActivateChildFn, Router } from '@angular/router';
import { Session } from '../auth/session';
import { ItemMenu } from '../shared/sidebar/sidebar';

const AUD = '/supervision/auditoria';
const TRANS = '/supervision/transparencia';

// Lo que ha hecho cada persona. El jefe general lo tiene aparte; la auditora, dentro de su Auditoría.
const PERSONAL: ItemMenu[] = [
  { etiqueta: 'Movimientos', routerLink: `${AUD}/bitacora` },
  { etiqueta: 'Ficha por químico', routerLink: `${AUD}/ficha` },
  { etiqueta: 'Errores por químico', routerLink: `${AUD}/errores` },
  { etiqueta: 'Quién contó', routerLink: `${AUD}/conteos` },
];
const REVISAR: ItemMenu[] = [
  { etiqueta: 'Alertas de auditoría', routerLink: `${AUD}/alertas` },
  { etiqueta: 'Caducados', routerLink: `${AUD}/caducados` },
  { etiqueta: 'Documentos firmados', routerLink: '/supervision/reportes/documentos' },
];
const MEDICAMENTO: ItemMenu[] = [
  { etiqueta: 'Trazabilidad', routerLink: `${AUD}/trazabilidad` },
  { etiqueta: 'Inventario por folio', routerLink: `${AUD}/inventario` },
  { etiqueta: 'Responsables por clave', routerLink: `${AUD}/responsables` },
  { etiqueta: 'Entradas y salidas', routerLink: `${AUD}/entradas-salidas` },
  { etiqueta: 'Consumo por fuente', routerLink: `${AUD}/consumo-fuente` },
];
const PACIENTES: ItemMenu[] = [
  { etiqueta: 'Recetas surtidas', routerLink: `${AUD}/recetas` },
  { etiqueta: 'Desabasto y sobreabasto', routerLink: `${AUD}/abasto` },
];
const TRANSPARENCIA: ItemMenu[] = [
  { etiqueta: 'Reportes del instituto', routerLink: `${TRANS}/instituto` },
  { etiqueta: 'Datos de compra por lote', routerLink: `${TRANS}/datos-compra` },
  { etiqueta: 'Inventario y consumo por área', routerLink: `${TRANS}/inventario` },
  { etiqueta: 'Recetas por clave', routerLink: `${TRANS}/recetas` },
  { etiqueta: 'Carta canje', routerLink: `${TRANS}/carta-canje` },
];

// Jefe general: todo, agrupado por área. Contabilidad se agrega cuando existan sus pantallas (las hacen otros compañeros).
const MENU_JEFE: ItemMenu[] = [
  { etiqueta: 'Inicio', routerLink: '/supervision', icono: 'inicio' },
  { etiqueta: 'Personal', icono: 'usuarios', hijos: PERSONAL },
  {
    etiqueta: 'Auditoría', icono: 'grafica', routerLink: AUD,
    hijos: [{ etiqueta: 'Revisar' }, ...REVISAR, { etiqueta: 'Medicamento' }, ...MEDICAMENTO, { etiqueta: 'Pacientes' }, ...PACIENTES],
  },
  {
    etiqueta: 'Farmacia', icono: 'ventanilla', routerLink: '/supervision/farmacia',
    hijos: [
      { etiqueta: 'Existencias de Farmacia', routerLink: '/supervision/farmacia/existencias' },
      { etiqueta: 'Asignar claves a químicos', routerLink: '/supervision/farmacia/responsables' },
      { etiqueta: 'Surtidos y hojas de baja', routerLink: '/supervision/farmacia/hojas-baja' },
    ],
  },
  {
    etiqueta: 'Almacén', icono: 'consultas', routerLink: '/supervision/consultas',
    hijos: [
      { etiqueta: 'Existencias', routerLink: '/supervision/consultas/existencias' },
      { etiqueta: 'CPM por clave', routerLink: '/supervision/cpm' },
      { etiqueta: 'Salidas registradas', routerLink: '/supervision/consultas/salidas' },
      { etiqueta: 'Préstamos y transferencias', routerLink: '/supervision/consultas/prestamos' },
      { etiqueta: 'Otras instituciones', routerLink: '/supervision/reportes/instituciones' },
      { etiqueta: 'Trazabilidad de canjes', routerLink: '/supervision/reportes/canjes' },
    ],
  },
  { etiqueta: 'Transparencia', icono: 'reportes', routerLink: TRANS, hijos: TRANSPARENCIA },
];

// Cada auxiliar solo ve lo suyo (el servidor también lo exige: ServicioPermisos.fueraDeSuSeccion).
const MENU_AUXILIAR: Record<string, ItemMenu[]> = {
  AUXILIAR_AUDITORIA: [
    { etiqueta: 'Revisar', icono: 'alertas', hijos: REVISAR },
    { etiqueta: 'Personal', icono: 'usuarios', hijos: PERSONAL },
    { etiqueta: 'Medicamento', icono: 'consultas', hijos: MEDICAMENTO },
    { etiqueta: 'Pacientes', icono: 'ventanilla', hijos: PACIENTES },
  ],
  AUXILIAR_TRANSPARENCIA: [{ etiqueta: 'Transparencia', icono: 'reportes', routerLink: TRANS, hijos: TRANSPARENCIA }],
  AUXILIAR_CONTABILIDAD: [{ etiqueta: 'Inicio', routerLink: '/supervision', icono: 'inicio' }],
};

/** Menú de Supervisión según el puesto; quien no es auxiliar ve todo. */
export function menuSupervision(puesto: string | undefined): ItemMenu[] {
  return MENU_AUXILIAR[puesto ?? ''] ?? MENU_JEFE;
}

/** A dónde se manda a ese puesto si abre una pantalla que no le toca; null si sí puede verla. */
export function destinoSiNoLeToca(puesto: string | undefined, url: string): string | null {
  const menu = MENU_AUXILIAR[puesto ?? ''];
  if (!menu) return null;
  const rutas = menu.flatMap((g) => (g.hijos ?? [g]).map((i) => i.routerLink!));
  return rutas.includes(url.split(/[?#]/)[0]) ? null : rutas[0];
}

export const puestoGuard: CanActivateChildFn = (_, state) => {
  const session = inject(Session);
  session.restaurarSesion();
  const destino = destinoSiNoLeToca(session.usuarioActual()?.puesto, state.url);
  return destino ? inject(Router).parseUrl(destino) : true;
};
