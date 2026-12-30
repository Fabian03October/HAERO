import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { catchError, throwError } from 'rxjs';

const PREFIJO = 'LOTE CADUCADO: ';
export const CONFIRMA_CADUCADO = 'X-Confirma-Caducado';

/**
 * Surtido capturado tarde con un lote que caducó después de entregarse: el servidor lo detiene y aquí se pregunta si se
 * registra. Vale para Ventanilla, Quimioterapia y Hospitalización; al aceptar se repite la misma solicitud confirmada.
 */
export const loteCaducadoInterceptor: HttpInterceptorFn = (request, next) =>
  next(request).pipe(
    catchError((error: unknown) => {
      const mensaje = error instanceof HttpErrorResponse && error.status === 409 ? String(error.error?.mensaje ?? '') : '';
      if (!mensaje.startsWith(PREFIJO) || request.headers.has(CONFIRMA_CADUCADO)) return throwError(() => error);
      const texto = mensaje.slice(PREFIJO.length);
      const motivo = prompt(`${texto}\n\n¿Registrarlo como surtido? Sus piezas dejan de contar como caducadas.\n\nMotivo (opcional):`, '');
      if (motivo === null) {
        return throwError(() => new HttpErrorResponse({ status: 409, url: request.url, error: { mensaje: `${texto} No se registró.` } }));
      }
      return next(request.clone({ setHeaders: { [CONFIRMA_CADUCADO]: encodeURIComponent(motivo.trim().slice(0, 150)) } }));
    }),
  );
