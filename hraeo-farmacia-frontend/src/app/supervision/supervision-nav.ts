import { ItemMenu } from '../shared/sidebar/sidebar';

// Menú de Supervisión compartido por todas sus pantallas. Todo es de solo lectura:
// Supervisión consulta, no registra movimientos.
export const SUPERVISION_MENU: ItemMenu[] = [
  { etiqueta: 'Inicio', routerLink: '/supervision', icono: 'inicio' },
  { etiqueta: 'Alertas de stock', routerLink: '/supervision/alertas', icono: 'alertas' },
  { etiqueta: 'CPM por clave', routerLink: '/supervision/cpm', icono: 'grafica' },
  {
    etiqueta: 'Consultas',
    icono: 'consultas',
    routerLink: '/supervision/consultas',
    hijos: [
      { etiqueta: 'Existencias', routerLink: '/supervision/consultas/existencias' },
      { etiqueta: 'Salidas registradas', routerLink: '/supervision/consultas/salidas' },
      { etiqueta: 'Préstamos y transferencias', routerLink: '/supervision/consultas/prestamos' },
      { etiqueta: 'SICOMED contra Intelisis', routerLink: '/supervision/consultas/intelisis' },
    ],
  },
  {
    // HU57: lo de Farmacia, de solo consulta.
    // shortcut: Transparencia y Contabilidad ven aquí Surtidos aunque el servidor les niega los pacientes (403); ocultarlos si estorba.
    etiqueta: 'Farmacia',
    icono: 'ventanilla',
    routerLink: '/supervision/farmacia',
    hijos: [
      { etiqueta: 'Existencias de Farmacia', routerLink: '/supervision/farmacia/existencias' },
      { etiqueta: 'Surtidos y hojas de baja', routerLink: '/supervision/farmacia/hojas-baja' },
    ],
  },
  {
    // HU62–HU69: reportes de auditoría.
    etiqueta: 'Auditoría',
    icono: 'grafica',
    routerLink: '/supervision/auditoria',
    hijos: [
      { etiqueta: 'Alertas de auditoría', routerLink: '/supervision/auditoria/alertas' },
      { etiqueta: 'Errores por químico', routerLink: '/supervision/auditoria/errores' },
      { etiqueta: 'Ficha por químico', routerLink: '/supervision/auditoria/ficha' },
      { etiqueta: 'Bitácoras', routerLink: '/supervision/auditoria/bitacora' },
      { etiqueta: 'Trazabilidad del medicamento', routerLink: '/supervision/auditoria/trazabilidad' },
      { etiqueta: 'Caducados', routerLink: '/supervision/auditoria/caducados' },
      { etiqueta: 'Responsables por clave', routerLink: '/supervision/auditoria/responsables' },
      { etiqueta: 'Inventario', routerLink: '/supervision/auditoria/inventario' },
      { etiqueta: 'Consumo por fuente', routerLink: '/supervision/auditoria/consumo-fuente' },
      { etiqueta: 'Entradas y salidas', routerLink: '/supervision/auditoria/entradas-salidas' },
      { etiqueta: 'Recetas surtidas', routerLink: '/supervision/auditoria/recetas' },
      { etiqueta: 'Desabasto y sobreabasto', routerLink: '/supervision/auditoria/abasto' },
    ],
  },
  {
    // HU67–HU71: Transparencia y carta canje.
    etiqueta: 'Transparencia',
    icono: 'reportes',
    routerLink: '/supervision/transparencia',
    hijos: [
      { etiqueta: 'Reportes del instituto', routerLink: '/supervision/transparencia/instituto' },
      { etiqueta: 'Datos de compra por lote', routerLink: '/supervision/transparencia/datos-compra' },
      { etiqueta: 'Inventario y consumo por área', routerLink: '/supervision/transparencia/inventario' },
      { etiqueta: 'Recetas por clave', routerLink: '/supervision/transparencia/recetas' },
      { etiqueta: 'Carta canje', routerLink: '/supervision/transparencia/carta-canje' },
    ],
  },
  {
    etiqueta: 'Reportes',
    icono: 'reportes',
    routerLink: '/supervision/reportes',
    hijos: [
      { etiqueta: 'Mermas por caducidad', routerLink: '/supervision/reportes/mermas' },
      { etiqueta: 'Trazabilidad de canjes', routerLink: '/supervision/reportes/canjes' },
      { etiqueta: 'Otras instituciones', routerLink: '/supervision/reportes/instituciones' },
      { etiqueta: 'Documentos firmados', routerLink: '/supervision/reportes/documentos' },
    ],
  },
];
