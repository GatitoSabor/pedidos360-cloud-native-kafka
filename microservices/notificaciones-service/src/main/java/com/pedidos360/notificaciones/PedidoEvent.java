package com.pedidos360.notificaciones;

import java.time.Instant;
import java.util.Set;

/** Valida el contrato de un evento antes de que el listener envíe una notificación. */
public record PedidoEvent(Long pedidoId, String tipo, String descripcion, String estado, Instant occurredAt) {
    private static final Set<String> TIPOS_VALIDOS = Set.of(
            "pedido.creado", "pedido.actualizado", "pedido.aprobado", "pedido.rechazado");
    private static final Set<String> ESTADOS_VALIDOS = Set.of("PENDIENTE", "APROBADO", "RECHAZADO");

    public PedidoEvent {
        if (pedidoId == null || pedidoId <= 0) throw new IllegalArgumentException("pedidoId debe ser positivo");
        if (tipo == null || !TIPOS_VALIDOS.contains(tipo)) throw new IllegalArgumentException("tipo de evento no permitido");
        if (descripcion == null || descripcion.isBlank() || descripcion.length() > 1000) {
            throw new IllegalArgumentException("descripcion es obligatoria y no puede superar 1000 caracteres");
        }
        if (estado == null || !ESTADOS_VALIDOS.contains(estado)) throw new IllegalArgumentException("estado no permitido");
        if (occurredAt == null) throw new IllegalArgumentException("occurredAt es obligatorio");
    }
}
