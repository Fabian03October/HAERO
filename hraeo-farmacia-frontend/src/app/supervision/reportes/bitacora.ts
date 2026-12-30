import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Session } from '../../auth/session';
import { AuditoriaApi, filtroGuardado, mesActual, periodoTexto } from './auditoria-api';
import { veePacientes } from './entradas-salidas';
import { GraficaBarras, sumarPor } from './grafica-barras';
import { Columna, Fila, TablaReporte } from './tabla-reporte';
import { VistaGraficas } from './vista-graficas';

export interface Movimiento {
  fecha: string; registrado: string | null; area: string; donde: string | null; tipo: string; usuarioId: number | null; usuario: string | null;
  clave: string | null; lote: string | null; cantidad: number | null; unidad: string | null; motivo: string | null; detalle: string | null; folio: string | null;
}
interface Consulta { fecha: string; usuario: string | null; area: string; que: string; valor: string | null }
interface CambioUsuario { fecha: string; realizadoPor: string | null; usuario: string | null; accion: string; detalle: string | null }
interface Persona { id: number; nombre: string; area: string }
type Vista = 'MOVIMIENTOS' | 'CONSULTAS' | 'USUARIOS';

/** Lo que guarda cada pantalla (ServicioBitacora). */
const TIPOS = {
  'Farmacia: recetas': ['Surtido', 'Devolución o cancelación', 'Devolución (dañado)', 'Cambio de clave', 'Cambio de fecha del surtido',
    'Clave quitada de la receta', 'Faltante al surtir', 'Receta cerrada: entregado antes de SICOMED', 'Resurtimiento', 'Reprogramación de quimio', 'Revisó cambios en la nota de quimio',
    'Alta del paciente', 'Hoja de baja', 'Baja por volumen a Intelisis', 'Cierre de carrito'],
  'Farmacia: inventario': ['Recepción de Almacén', 'Entrada directa', 'Solicitud a Almacén', 'Cambio de estante', 'Estante asignado en el conteo',
    'Estante asignado al recibir', 'Baja por caducidad', 'Baja por daño', 'Baja por extravío', 'Baja por stock de un área', 'Corrección de lote', 'Conteo del responsable',
    'Acta de caducados entregada a Almacén', 'Acta de caducados deshecha', 'Subió el vale de despacho firmado',
    'Responsable de clave asignado', 'Responsable de clave quitado'],
  'Farmacia: quirófano': ['Caja de quirófano: alta', 'Caja de quirófano: armado', 'Caja de quirófano: entrega', 'Caja de quirófano: devolución', 'Caja de quirófano: cambio de código'],
  Almacén: ['Entrada', 'Carga inicial', 'Salida a Farmacia', 'Baja por caducidad', 'Reubicación', 'Ajuste (entrada)', 'Ajuste (salida)',
    'Canje (entrada)', 'Canje (salida)', 'Solicitud cerrada', 'Solicitud cancelada', 'Solicitud rechazada', 'Faltante al despachar', 'Pedido cancelado',
    'Solicitud de pedido', 'Cita con proveedor', 'Préstamo a otra institución', 'Préstamo de otra institución', 'Transferencia a otra institución',
    'Transferencia de otra institución', 'Baja definitiva (recolección)', 'Acta de caducados recibida', 'Subió el acta firmada',
    'Subió documento de carta canje'],
};

export const fechaHora = (f: string | null) => (f ? new Date(f).toLocaleString('es-MX', { dateStyle: 'short', timeStyle: 'short' }) : null);
const otroDia = (m: Movimiento) => !!m.registrado && m.registrado.slice(0, 10) !== m.fecha.slice(0, 10);

/** Columnas y renglón de un movimiento: los usa también la ficha por químico. */
export const COLUMNAS_MOVIMIENTOS: Columna[] = [
  { id: 'fecha', titulo: 'Cuándo' }, { id: 'registrado', titulo: 'Capturado el' }, { id: 'usuario', titulo: 'Quién' },
  { id: 'area', titulo: 'Área' }, { id: 'donde', titulo: 'Dónde' }, { id: 'tipo', titulo: 'Qué hizo' }, { id: 'clave', titulo: 'Clave' },
  { id: 'lote', titulo: 'Lote' }, { id: 'cantidad', titulo: 'Cantidad' }, { id: 'unidad', titulo: 'Unidad' },
  { id: 'motivo', titulo: 'Por qué' }, { id: 'detalle', titulo: 'Detalle' }, { id: 'folio', titulo: 'Folio' },
];
export const filaMovimiento = (m: Movimiento): Fila => ({
  fecha: fechaHora(m.fecha), registrado: otroDia(m) ? `${fechaHora(m.registrado)} (otro día)` : null, usuario: m.usuario,
  area: m.area === 'ALMACEN' ? 'Almacén' : 'Farmacia', donde: m.donde, tipo: m.tipo, clave: m.clave, lote: m.lote,
  cantidad: m.cantidad === null ? null : m.cantidad.toLocaleString('es-MX'), unidad: m.unidad, motivo: m.motivo, detalle: m.detalle, folio: m.folio,
});

// Bitácoras de Auditoría: movimientos (qué hizo cada persona, cuándo, dónde, con qué y por qué), consultas (quién buscó qué)
// y usuarios y permisos (altas, puestos, permisos, contraseñas, claves a cargo).
@Component({
  selector: 'app-bitacora',
  imports: [FormsModule, GraficaBarras, TablaReporte, VistaGraficas],
  styleUrls: ['../../almacen/recepcion-almacen/recepcion-comun.css', '../../almacen/despacho/despacho-comun.css', './reportes.css'],
  template: `
    <header class="screen-heading">
      <p class="eyebrow">Auditoría · Solo lectura</p>
      <h1>Bitácoras</h1>
      <p><strong>Movimientos</strong>: todo lo que guardó cada persona en Farmacia y Almacén: qué hizo, cuándo (y cuándo lo capturó si fue
        otro día), dónde, con qué clave, lote y cantidad, por qué y con qué folio. Lo que hizo el sistema solo sale a nombre de "Sistema".
        <strong>Consultas</strong>: quién buscó qué paciente, lote o carrito. <strong>Usuarios y permisos</strong>: altas, puestos, permisos,
        contraseñas y claves a cargo.</p>
    </header>

    <nav class="report-filters">
      <select [ngModel]="vista()" (ngModelChange)="cambiar($event)" aria-label="Bitácora">
        <option value="MOVIMIENTOS">Bitácora de movimientos</option>
        @if (pacientes) { <option value="CONSULTAS">Bitácora de consultas</option> }
        <option value="USUARIOS">Usuarios y permisos</option>
      </select>
    </nav>

    @if (vista() === 'MOVIMIENTOS') {
      <div class="counters-row">
        <span>Movimientos: <strong>{{ datos().length.toLocaleString('es-MX') }}</strong></span>
        <span>Personas: <strong>{{ personasEnLista() }}</strong></span>
        <span>Capturados otro día: <strong>{{ capturadosOtroDia() }}</strong></span>
      </div>
    }

    <section class="card">
      <div class="report-filters">
        <label>Desde <input type="date" [ngModel]="desde()" (ngModelChange)="desde.set($event)" /></label>
        <label>hasta <input type="date" [ngModel]="hasta()" (ngModelChange)="hasta.set($event)" /></label>
        @if (vista() !== 'USUARIOS') {
          <select [ngModel]="persona()" (ngModelChange)="persona.set($event)" aria-label="Persona">
            <option value="">Todas las personas</option>
            @for (p of personas(); track p.id) { <option [value]="p.id">{{ p.nombre }} · {{ p.area === 'ALMACEN' ? 'Almacén' : p.area === 'FARMACIA' ? 'Farmacia' : 'Sistema' }}</option> }
          </select>
        }
        @if (vista() === 'MOVIMIENTOS') {
          <select [ngModel]="area()" (ngModelChange)="area.set($event)" aria-label="Área">
            <option value="">Farmacia y Almacén</option>
            <option value="FARMACIA">Farmacia</option>
            <option value="ALMACEN">Almacén</option>
          </select>
          <select [ngModel]="tipo()" (ngModelChange)="tipo.set($event)" aria-label="Qué hizo">
            <option value="">Todos los movimientos</option>
            @for (g of grupos; track g[0]) {
              <optgroup [label]="g[0]">@for (t of g[1]; track t) { <option [value]="t">{{ t }}</option> }</optgroup>
            }
          </select>
          <input [ngModel]="clave()" (ngModelChange)="clave.set($event)" placeholder="Clave (opcional)" />
          <input [ngModel]="lote()" (ngModelChange)="lote.set($event)" placeholder="Lote (opcional)" />
        }
        <button type="button" class="export-button" (click)="consultar()" [disabled]="cargando()">{{ cargando() ? 'Consultando…' : 'Consultar' }}</button>
      </div>
      @if (error()) { <div class="message error">{{ error() }}</div> }
      @if (recortado()) { <div class="message error">Hay más de 20,000 movimientos: se muestran los más recientes. Acorta el periodo o filtra por persona o movimiento.</div> }
      @switch (vista()) {
        @case ('MOVIMIENTOS') {
          <app-vista-graficas>
<div class="graficas" graficas>
            <app-grafica-barras titulo="Movimientos por persona" [filas]="graficaPersona()" />
            <app-grafica-barras titulo="Qué se hizo" [filas]="graficaTipo()" />
          </div>
          <app-tabla-reporte id="bitacora" titulo="Bitácora de movimientos" [periodo]="periodo()" [columnas]="columnas" [filas]="filas()"
            [resaltar]="marcar" vacio="No hay movimientos con estos filtros." />
</app-vista-graficas>
        }
        @case ('CONSULTAS') {
          <app-tabla-reporte id="bitacora-consultas" titulo="Bitácora de consultas" [periodo]="periodo()" [columnas]="columnasConsultas"
            [filas]="filasConsultas()" vacio="Nadie consultó nada en este periodo." />
        }
        @case ('USUARIOS') {
          <app-tabla-reporte id="bitacora-usuarios" titulo="Usuarios y permisos" [periodo]="periodo()" [columnas]="columnasUsuarios"
            [filas]="filasUsuarios()" vacio="No hubo cambios de usuarios en este periodo." />
        }
      }
    </section>
  `,
  styles: [`.counters-row { display: flex; flex-wrap: wrap; gap: 18px; margin: 0 0 12px; font-size: 13px; color: #6f6c68; }`],
})
export class Bitacora {
  private readonly api = inject(AuditoriaApi);
  readonly pacientes = veePacientes(inject(Session).usuarioActual()?.puesto);
  readonly grupos = Object.entries(TIPOS);
  readonly vista = signal<Vista>('MOVIMIENTOS');
  readonly desde = signal(mesActual().desde);
  readonly hasta = signal(mesActual().hasta);
  readonly persona = signal('');
  readonly area = filtroGuardado('bitacora', 'area', '');
  readonly tipo = filtroGuardado('bitacora', 'tipo', '');
  readonly clave = signal('');
  readonly lote = signal('');
  readonly personas = signal<Persona[]>([]);
  readonly datos = signal<Movimiento[]>([]);
  readonly consultas = signal<Consulta[]>([]);
  readonly cambios = signal<CambioUsuario[]>([]);
  readonly recortado = signal(false);
  readonly cargando = signal(false);
  readonly error = signal('');
  readonly periodo = signal('');
  readonly marcar = (f: Fila) => String(f['registrado'] ?? '').includes('otro día');

  readonly columnas = COLUMNAS_MOVIMIENTOS;
  readonly columnasConsultas: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'usuario', titulo: 'Quién' }, { id: 'area', titulo: 'Área' }, { id: 'que', titulo: 'Qué consultó' },
    { id: 'valor', titulo: 'Qué buscó' },
  ];
  readonly columnasUsuarios: Columna[] = [
    { id: 'fecha', titulo: 'Cuándo' }, { id: 'realizadoPor', titulo: 'Quién lo hizo' }, { id: 'usuario', titulo: 'A qué usuario' },
    { id: 'accion', titulo: 'Qué hizo' }, { id: 'detalle', titulo: 'Detalle' },
  ];

  readonly filas = computed<Fila[]>(() => this.datos().map(filaMovimiento));
  readonly filasConsultas = computed<Fila[]>(() => this.consultas().map((c) => ({ ...c, fecha: fechaHora(c.fecha) })));
  readonly filasUsuarios = computed<Fila[]>(() => this.cambios().map((c) => ({ ...c, fecha: fechaHora(c.fecha) })));
  readonly graficaPersona = computed(() => sumarPor(this.datos(), (m) => m.usuario));
  readonly graficaTipo = computed(() => sumarPor(this.datos(), (m) => m.tipo));
  readonly personasEnLista = computed(() => new Set(this.datos().map((m) => m.usuarioId)).size);
  readonly capturadosOtroDia = computed(() => this.datos().filter(otroDia).length);

  constructor() {
    this.api.get<Persona[]>('bitacora/personas').subscribe({ next: (l) => this.personas.set(l), error: () => {} });
    this.consultar();
  }

  cambiar(v: Vista): void {
    this.vista.set(v);
    this.consultar();
  }

  consultar(): void {
    if (!this.desde() || !this.hasta() || this.desde() > this.hasta()) {
      this.error.set('Elige un periodo válido: la fecha inicial no puede ser después de la final.');
      return;
    }
    this.error.set('');
    this.cargando.set(true);
    const listo = () => { this.periodo.set(periodoTexto(this.desde(), this.hasta())); this.cargando.set(false); };
    const fallo = (e: { error?: { mensaje?: string } }) => { this.error.set(e?.error?.mensaje ?? 'No se pudo consultar la bitácora.'); this.cargando.set(false); };
    const periodo = { desde: this.desde(), hasta: this.hasta() };
    if (this.vista() === 'CONSULTAS') {
      this.api.get<Consulta[]>('pacientes/bitacora-consultas', { ...periodo, usuario: this.persona() })
        .subscribe({ next: (l) => { this.consultas.set(l); this.recortado.set(false); listo(); }, error: fallo });
    } else if (this.vista() === 'USUARIOS') {
      this.api.get<CambioUsuario[]>('bitacora/usuarios', periodo)
        .subscribe({ next: (l) => { this.cambios.set(l); this.recortado.set(false); listo(); }, error: fallo });
    } else {
      this.api.get<{ movimientos: Movimiento[]; recortado: boolean }>('bitacora', {
        ...periodo, usuario: this.persona(), area: this.area(), tipo: this.tipo(), clave: this.clave().trim(), lote: this.lote().trim(),
      }).subscribe({ next: (r) => { this.datos.set(r.movimientos); this.recortado.set(r.recortado); listo(); }, error: fallo });
    }
  }
}
