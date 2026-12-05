package com.pedidos360.documentos;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class PedidoEventValidationTest {
    @Test
    void acceptsAValidContract() {
        assertDoesNotThrow(() -> new PedidoEvent(1L, "pedido.aprobado", "Solicitud válida", "APROBADO", Instant.now()));
    }

    @Test
    void rejectsAnInvalidContract() {
        assertThrows(IllegalArgumentException.class,
                () -> new PedidoEvent(0L, "tipo.invalido", "", "OTRO", null));
    }
}
