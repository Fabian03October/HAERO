import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { CONFIRMA_CADUCADO, loteCaducadoInterceptor } from './lote-caducado-interceptor';

describe('lote que caducó después de surtirse', () => {
  const error = { mensaje: 'LOTE CADUCADO: El lote A caducó el 07/12/2026.' };
  let http: HttpClient;
  let red: HttpTestingController;
  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(withInterceptors([loteCaducadoInterceptor])), provideHttpClientTesting()] });
    http = TestBed.inject(HttpClient);
    red = TestBed.inject(HttpTestingController);
  });
  afterEach(() => vi.unstubAllGlobals());

  it('al aceptar repite la solicitud confirmada, aunque el motivo vaya vacío', () => {
    vi.stubGlobal('prompt', () => '');
    let ok = false;
    http.post('/x', { a: 1 }).subscribe(() => (ok = true));
    red.expectOne('/x').flush(error, { status: 409, statusText: 'Conflict' });
    const otra = red.expectOne('/x');
    expect(otra.request.headers.get(CONFIRMA_CADUCADO)).toBe('');
    expect(otra.request.body).toEqual({ a: 1 });
    otra.flush({});
    expect(ok).toBe(true);
  });

  it('al cancelar no se registra y el mensaje queda limpio', () => {
    vi.stubGlobal('prompt', () => null);
    let mensaje = '';
    http.post('/x', {}).subscribe({ error: (e) => (mensaje = e.error.mensaje) });
    red.expectOne('/x').flush(error, { status: 409, statusText: 'Conflict' });
    red.expectNone('/x');
    expect(mensaje).toBe('El lote A caducó el 07/12/2026. No se registró.');
  });
});
