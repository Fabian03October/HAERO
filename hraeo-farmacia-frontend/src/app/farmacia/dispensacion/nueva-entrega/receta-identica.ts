/** Folio de otra receta que ya trae TODAS las claves de esta (receta idéntica, ya surtida), o null. */
export function recetaIdentica(claves: string[], previas: { receta: string; clave: string }[]): string | null {
  if (!claves.length) return null;
  const porReceta = new Map<string, Set<string>>();
  for (const p of previas) porReceta.set(p.receta, (porReceta.get(p.receta) ?? new Set<string>()).add(p.clave));
  for (const [receta, deEsa] of porReceta) if (claves.every((c) => deEsa.has(c))) return receta;
  return null;
}
