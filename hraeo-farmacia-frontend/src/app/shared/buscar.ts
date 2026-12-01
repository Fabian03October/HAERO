/** Sin acentos y en mayúsculas, separado en palabras. */
function palabras(texto: string | null | undefined): string[] {
  return (texto ?? '').normalize('NFD').replace(/\p{M}/gu, '').toUpperCase().split(/\s+/).filter(Boolean);
}

/**
 * Igual que en el backend (NombrePaciente.contiene): "jimenez fabian" encuentra "FABIAN JIMENEZ CASTILLEJOS" en cualquier
 * orden y sin acentos. También encuentra al paciente guardado con menos palabras ("FABIAN JIMENEZ" para
 * "fabian jimenez castillejos") si coinciden al menos dos. `texto` es todo lo que se puede buscar (cama, expediente…).
 */
export function coincide(texto: string, buscado: string, nombre?: string | null): boolean {
  const busca = palabras(buscado);
  if (!busca.length) return true;
  const del = palabras(texto);
  if (busca.every((p) => del.some((d) => d.includes(p)))) return true;
  const delNombre = palabras(nombre);
  return delNombre.length >= 2 && delNombre.every((p) => busca.includes(p));
}

/** Solo los dígitos ("010.000.1937.00" → "010000193700"). */
const digitos = (texto: string) => texto.replace(/\D/g, '');

/**
 * La clave contiene lo buscado con o sin puntos: "1937", "1937.00", "193700" o "5721.01" encuentran su clave.
 * Lo usan todos los buscadores de medicamento.
 */
export function coincideClave(clave: string, buscado: string): boolean {
  const texto = buscado.trim().toUpperCase();
  if (!texto) return false;
  if (clave.toUpperCase().includes(texto)) return true;
  const numeros = digitos(texto);
  return numeros.length >= 3 && numeros.length === texto.replace(/[.\s-]/g, '').length && digitos(clave).includes(numeros);
}

/** La clave escrita completa, o la única del catálogo que coincide con esos números; null si no hay o hay varias. */
export function resolverClave(buscado: string, claves: readonly string[]): string | null {
  const texto = buscado.trim();
  if (!texto) return null;
  const exacta = claves.find((c) => c.toUpperCase() === texto.toUpperCase());
  if (exacta) return exacta;
  const coinciden = claves.filter((c) => coincideClave(c, texto));
  return coinciden.length === 1 ? coinciden[0] : null;
}
