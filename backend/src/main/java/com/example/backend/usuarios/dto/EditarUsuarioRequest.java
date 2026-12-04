package com.example.backend.usuarios.dto;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class EditarUsuarioRequest {
    private String nombreCompleto;
    // null = no cambia (así siguen funcionando quienes no lo mandan).
    private String nombreUsuario;
    private String turno;
    private String correo;
    private String rol;
}
