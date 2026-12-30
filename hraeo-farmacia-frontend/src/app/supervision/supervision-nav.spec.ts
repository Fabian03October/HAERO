import { destinoSiNoLeToca, menuSupervision } from './supervision-nav';

const rutas = (puesto?: string) => menuSupervision(puesto).flatMap((g) => (g.hijos ?? [g]).map((i) => i.routerLink)).filter((r): r is string => !!r);

describe('menú de Supervisión por puesto', () => {
  it('la auditora no ve Transparencia, Farmacia ni Almacén, y Transparencia solo lo suyo', () => {
    expect(rutas('AUXILIAR_AUDITORIA').some((r) => /transparencia|farmacia|consultas|cpm/.test(r))).toBe(false);
    expect(rutas('AUXILIAR_TRANSPARENCIA').every((r) => r.startsWith('/supervision/transparencia/'))).toBe(true);
  });
  it('el jefe general ve todo lo de los auxiliares, sin repetir', () => {
    const jefe = rutas('JEFE_GENERAL');
    expect([...rutas('AUXILIAR_AUDITORIA'), ...rutas('AUXILIAR_TRANSPARENCIA')].filter((r) => !jefe.includes(r))).toEqual([]);
    expect(new Set(jefe).size).toBe(jefe.length);
  });
  it('quien abre lo que no le toca va a su primera pantalla', () => {
    expect(destinoSiNoLeToca('AUXILIAR_AUDITORIA', '/supervision')).toBe('/supervision/auditoria/alertas');
    expect(destinoSiNoLeToca('AUXILIAR_AUDITORIA', '/supervision/auditoria/ficha?usuario=3')).toBeNull();
    expect(destinoSiNoLeToca('AUXILIAR_TRANSPARENCIA', '/supervision/auditoria/bitacora')).toBe('/supervision/transparencia/instituto');
    expect(destinoSiNoLeToca('AUXILIAR_CONTABILIDAD', '/supervision')).toBeNull();
    expect(destinoSiNoLeToca('JEFE_GENERAL', '/supervision/cpm')).toBeNull();
  });
});
