package com.example.backend.usuarios.service;

import com.example.backend.intelisis.service.ServicioIntelisis;
import com.example.backend.usuarios.dto.PanelAdminResponse;
import com.example.backend.usuarios.dto.PanelAdminResponse.UsuarioPendiente;
import com.example.backend.usuarios.entity.Rol;
import com.example.backend.usuarios.entity.Usuario;
import com.example.backend.usuarios.repository.BitacoraUsuarioRepository;
import com.example.backend.usuarios.repository.UsuarioRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServicioPanelAdminTest {

    @Mock private UsuarioRepository usuarioRepository;
    @Mock private BitacoraUsuarioRepository bitacoraRepository;
    @Mock private ServicioIntelisis servicioIntelisis;
    @Mock private JdbcTemplate jdbc;

    @TempDir Path carpeta;

    private ServicioPanelAdmin servicio;
    private long siguienteId = 1;

    @BeforeEach
    void configurar() throws Exception {
        Path version = carpeta.resolve("version-instalada.txt");
        Files.writeString(version, "﻿sicomed-2026-12-08-1\r\n");
        servicio = new ServicioPanelAdmin(usuarioRepository, bitacoraRepository, servicioIntelisis, jdbc, version.toString());
        when(bitacoraRepository.findTop10ByOrderByFechaDesc()).thenReturn(List.of());
        when(servicioIntelisis.estado()).thenThrow(new RuntimeException("sin tablas espejo"));
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(57);
    }

    @Test
    void cuentaPorRolYJuntaLosPendientes() {
        LocalDateTime ahora = LocalDateTime.now();
        Usuario bloqueado = usuario("Ana Bloqueada", "FARMACIA", true, ahora.minusDays(1));
        bloqueado.setBloqueadoHasta(ahora.plusMinutes(10));
        Usuario bloqueoVencido = usuario("Beto Vencido", "FARMACIA", true, ahora.minusDays(1));
        bloqueoVencido.setBloqueadoHasta(ahora.minusMinutes(10));
        Usuario temporal = usuario("Carla Temporal", "ALMACEN", true, null);
        temporal.setDebeCambiarContrasena(true);
        Usuario olvidado = usuario("Dario Olvidado", "SUPERVISION", true, ahora.minusDays(45));
        Usuario nuncaEntroViejo = usuario("Elena Nunca", "ALMACEN", true, null);
        nuncaEntroViejo.setFechaCreacion(ahora.minusDays(60));
        Usuario inactivo = usuario("Fer Inactivo", "ALMACEN", false, ahora.minusDays(90));
        Usuario admin = usuario("Admin", "ADMIN", true, ahora.minusDays(100));
        Usuario sistema = usuario("Sistema", "ADMIN", true, null);
        sistema.setNombreUsuario("sistema");

        when(usuarioRepository.findAll()).thenReturn(
                List.of(bloqueado, bloqueoVencido, temporal, olvidado, nuncaEntroViejo, inactivo, admin, sistema));

        PanelAdminResponse panel = servicio.panel();

        assertThat(panel.activos()).isEqualTo(6);
        assertThat(panel.inactivos()).isEqualTo(1);
        assertThat(panel.activosPorRol())
                .containsEntry("FARMACIA", 2L).containsEntry("ALMACEN", 2L)
                .containsEntry("SUPERVISION", 1L).containsEntry("ADMIN", 1L);
        assertThat(nombres(panel.bloqueados())).containsExactly("Ana Bloqueada");
        assertThat(panel.bloqueados().get(0).bloqueadoHasta()).isNotNull();
        assertThat(nombres(panel.contrasenaTemporal())).containsExactly("Carla Temporal");
        // El administrador no se cuenta como "sin entrar"; los inactivos tampoco.
        assertThat(nombres(panel.sinEntrar())).containsExactly("Dario Olvidado", "Elena Nunca");
        assertThat(nombres(panel.ultimosAccesos()).get(0)).isIn("Ana Bloqueada", "Beto Vencido");
    }

    @Test
    void sistemaLeeVersionYMigracionAunqueIntelisisFalle() {
        when(usuarioRepository.findAll()).thenReturn(List.of());

        PanelAdminResponse.Sistema sistema = servicio.panel().sistema();

        assertThat(sistema.version()).isEqualTo("sicomed-2026-12-08-1");
        assertThat(sistema.migracion()).isEqualTo(57);
        assertThat(sistema.enMarchaDesde()).isNotNull();
        assertThat(sistema.intelisisDisponible()).isFalse();
        assertThat(sistema.intelisisMotivo()).isEqualTo("No se pudo consultar el estado.");
    }

    private Usuario usuario(String nombre, String rol, boolean activo, LocalDateTime ultimoAcceso) {
        Rol r = new Rol();
        r.setNombre(rol);
        Usuario u = new Usuario();
        u.setId(siguienteId++);
        u.setNombreCompleto(nombre);
        u.setNombreUsuario(nombre.toLowerCase().replace(" ", ""));
        u.setRol(r);
        u.setActivo(activo);
        u.setDebeCambiarContrasena(false);
        u.setUltimoAcceso(ultimoAcceso);
        return u;
    }

    private static List<String> nombres(List<UsuarioPendiente> lista) {
        return lista.stream().map(UsuarioPendiente::nombreCompleto).toList();
    }
}
