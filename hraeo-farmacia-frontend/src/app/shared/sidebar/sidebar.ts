import { Component, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { IsActiveMatchOptions, NavigationEnd, Router, RouterLink, RouterLinkActive } from '@angular/router';
import { filter, map } from 'rxjs';
import { ROL_ETIQUETA, Session } from '../../auth/session';
import { MenuMovil } from '../menu-movil';
import { ICONOS, Icono } from './iconos';

export interface ItemMenu {
  etiqueta: string;
  routerLink?: string;
  etiquetaExtra?: string;
  // Ícono de las opciones de primer nivel (ver iconos.ts).
  icono?: Icono;
  // Un hijo sin routerLink es un subtítulo dentro del submenú.
  // Si tiene hijos se muestra como submenú desplegable; routerLink es el prefijo
  // de ruta del grupo y sirve para abrirlo cuando alguna de sus páginas está activa.
  hijos?: ItemMenu[];
  // Si devuelve true, la opción no se muestra (por ejemplo, el inventario inicial ya guardado).
  oculto?: () => boolean;
}

@Component({
  selector: 'app-sidebar',
  imports: [RouterLink, RouterLinkActive],
  templateUrl: './sidebar.html',
  styleUrl: './sidebar.css',
  host: { '[class.abierto]': 'menu.abierto()', '[class.oculto]': 'menu.oculto()' },
})
export class Sidebar {
  readonly items = input.required<ItemMenu[]>();

  protected readonly menu = inject(MenuMovil);
  protected readonly session = inject(Session);
  protected readonly rolEtiqueta = ROL_ETIQUETA;
  protected readonly iconos = ICONOS;
  private readonly router = inject(Router);

  private readonly url = toSignal(
    this.router.events.pipe(
      filter((evento) => evento instanceof NavigationEnd),
      map(() => this.router.url),
    ),
    { initialValue: this.router.url },
  );

  // Grupos que el usuario abrió o cerró a mano; si no hay preferencia, el grupo
  // se abre solo cuando la página actual pertenece a él.
  private readonly preferencias = signal<Record<string, boolean>>({});

  // Ruta exacta, pero ignorando parámetros de consulta.
  protected readonly opcionesActivo: IsActiveMatchOptions = {
    paths: 'exact',
    queryParams: 'ignored',
    matrixParams: 'ignored',
    fragment: 'ignored',
  };

  constructor() {
    // En celular el menú se cierra solo al cambiar de página.
    this.router.events
      .pipe(filter((evento) => evento instanceof NavigationEnd), takeUntilDestroyed())
      .subscribe(() => this.menu.cerrar());
  }

  // Un grupo contiene la página actual si es una de sus opciones; si no lo es de ningún
  // grupo, se usa su prefijo de ruta (páginas internas como imprimir). Así una opción
  // cuya ruta cae bajo el prefijo de otro grupo solo marca el grupo donde está.
  protected contieneRutaActual(item: ItemMenu): boolean {
    const ruta = this.url().split(/[?#]/)[0];
    const bajo = (link?: string) => !!link && (ruta === link || ruta.startsWith(`${link}/`));
    const esDeHijos = (grupo: ItemMenu) => !!grupo.hijos?.some((hijo) => bajo(hijo.routerLink));
    if (esDeHijos(item)) return true;
    return bajo(item.routerLink) && !this.items().some((otro) => otro !== item && esDeHijos(otro));
  }

  protected estaAbierto(item: ItemMenu): boolean {
    return this.preferencias()[item.etiqueta] ?? this.contieneRutaActual(item);
  }

  protected alternar(item: ItemMenu): void {
    const abierto = this.estaAbierto(item);
    this.preferencias.update((actual) => ({ ...actual, [item.etiqueta]: !abierto }));
  }
}
