# Pedidos360 - Parcial 2 (EP3 y EP4)

Extensión de la EP1 que conserva React/Vite como frontend y separa las responsabilidades asíncronas en microservicios Spring Boot conectados a un clúster RabbitMQ de dos nodos.

## Arquitectura

```text
React/Vite -> API Gateway + JWT -> pedidos-service -> PostgreSQL
                                      |
                                      | Topic: pedidos.events
        +-----------------------------+----------------------------+
        |                              |                            |
notificaciones-service          documentos-service            auditoria-service
pedido.*                        pedido.aprobado               pedido.rechazado
notificaciones.queue            documentos.queue              auditoria.queue
        |                              |                            |
notificaciones.dlq              documentos.dlq                auditoria.dlq
        \_____________________ Direct: pedidos.dlx _____________/

rabbitmq-admin-service: REST para crear/eliminar queues, exchanges y bindings.

Kafka en paralelo:
pedidos-service -> pedidos.events.v1 -> auditoria-service
pedidos-service -> pedidos.decisions.v1 -> notificaciones-service, documentos-service

kafka-admin-service: REST para administrar tópicos, configuraciones y consumer groups.
```

| Evento | Productor | Consumidor | Uso |
|---|---|---|---|
| `pedido.creado`, `pedido.actualizado` | pedidos-service | notificaciones-service | Informar cambios de una solicitud |
| `pedido.aprobado` | pedidos-service | notificaciones-service, documentos-service | Notificar y generar comprobante |
| `pedido.rechazado` | pedidos-service | notificaciones-service, auditoria-service | Notificar y registrar auditoría |

Cada cola principal es durable, tiene una DLQ durable y está unida al exchange `pedidos.dlx` de tipo **direct**. Los eventos de negocio se distribuyen mediante `pedidos.events`, de tipo **topic**. Los consumidores usan ACK manual; ante un fallo ejecutan tres intentos con backoff (1 s, 2 s y 4 s) y, al agotarlos, RabbitMQ rechaza sin requeue y entrega el mensaje en su DLQ. Los detalles de nombres y bindings están centralizados en `RabbitTopologyConfig` del `pedidos-service`.

## Componentes

- `frontend/`: cliente React existente, autenticado con Cognito/OIDC.
- `backend/`: **pedidos-service**, CRUD, PostgreSQL, validación JWT y productor de eventos.
- `microservices/notificaciones-service/`: listener de `notificaciones.queue`.
- `microservices/documentos-service/`: listener de `documentos.queue`.
- `microservices/auditoria-service/`: listener de `auditoria.queue`.
- `microservices/rabbitmq-admin-service/`: administración REST de RabbitMQ.
- `microservices/kafka-admin-service/`: administración REST de Kafka (tópicos, configuraciones y consumer groups).
- `docker-compose.rabbitmq.yml`: dos nodos RabbitMQ (AMQP: 5672/5673; UI: 15672/15673).
- `docker-compose.kafka.yml`: tres ZooKeepers, tres brokers Kafka y Kafka UI (`http://localhost:8088`).

## Streaming Kafka EP5

Kafka complementa RabbitMQ: cada cambio sigue publicándose en `pedidos.events` de RabbitMQ para conservar el flujo de colas y DLQ, y además se emite como evento JSON con key `pedidoId` hacia Kafka.

| Tópico | Productor | Consumer group | Propósito | Configuración |
|---|---|---|---|---|
| `pedidos.events.v1` | pedidos-service | `auditoria-stream-v1` | Trazabilidad de creación y actualizaciones | 3 particiones, 3 réplicas, retención 7 días |
| `pedidos.decisions.v1` | pedidos-service | `notificaciones-stream-v1`, `documentos-stream-v1` | Reaccionar a aprobaciones y rechazos | 3 particiones, 3 réplicas, retención 30 días |

Los consumers registran tópico, partición y offset. Ante una descripción con `[FALLAR-KAFKA]`, realizan tres reintentos con espera de un segundo y después registran el descarte contextualizado. Esto permite demostrar tanto operación normal como tratamiento controlado de errores.

### Deserialización y validación de eventos

El producer serializa `PedidoEvent` como JSON y no publica cabeceras de tipo. Cada consumer usa `ErrorHandlingDeserializer`, cuyo delegado es `JsonDeserializer` configurado con un tipo por defecto y una lista cerrada de paquetes confiables. De esta forma el payload nunca determina qué clase Java se instancia.

Al construir el DTO se valida que `pedidoId` sea positivo, que `tipo` y `estado` pertenezcan al contrato, que `descripcion` no sea vacía ni exceda 1000 caracteres y que exista `occurredAt`. Un JSON malformado o un contrato inválido se registra con tópico, partición y offset y se descarta sin reintentos, porque volver a leer el mismo payload no lo corrige. Los errores de lógica de negocio sí conservan los tres reintentos configurados.

Para probarlo, publica un JSON inválido o incompleto en un tópico desde Kafka UI o CLI y luego publica un evento válido: el log debe mostrar el descarte contextualizado y el consumer group debe seguir procesando el siguiente evento válido.

## Ejecución local

1. Levantar RabbitMQ:

```powershell
docker compose -f docker-compose.rabbitmq.yml up -d
docker exec rabbitmq-1 rabbitmqctl cluster_status
```

2. Levantar Kafka y Kafka UI:

```powershell
docker compose -f docker-compose.kafka.yml up -d
```

Kafka UI queda disponible en `http://localhost:8088`. Cuando los tres brokers estén disponibles, iniciar `backend` crea los dos tópicos mediante `KafkaTopicConfig`.

3. En terminales separadas, iniciar los servicios en este orden: `backend`, `microservices/notificaciones-service`, `microservices/documentos-service`, `microservices/auditoria-service`, `microservices/rabbitmq-admin-service` y `microservices/kafka-admin-service`.

```powershell
./mvnw.cmd spring-boot:run
```

Para demostrar mensajería local sin depender de RDS, inicia `backend` con el perfil H2: `./mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=messaging-demo"`.

Para el perfil que usa PostgreSQL, define `DB_PASSWORD` en el entorno antes de iniciar el backend. El repositorio incluye `.env.example` como referencia y no contiene la contraseña real.

4. Configurar e iniciar `frontend`. Copia `frontend/.env.example` como `frontend/.env.local` y reemplaza los valores de Cognito y la URL del API. Después ejecuta `npm install` y `npm run dev`.

Los usuarios de RabbitMQ Management son `guest/guest` en `http://localhost:15672` y `http://localhost:15673`.

## API del administrador

El servicio de administración expone las siguientes operaciones, todas con validación de nombres:

```text
POST   /api/rabbitmq/queues       { "name": "demo.queue", "durable": true }
DELETE /api/rabbitmq/queues/{name}
POST   /api/rabbitmq/exchanges    { "name": "demo.events", "type": "topic", "durable": true }
DELETE /api/rabbitmq/exchanges/{name}
POST   /api/rabbitmq/bindings     { "queue": "demo.queue", "exchange": "demo.events", "routingKey": "pedido.*" }
DELETE /api/rabbitmq/bindings     { "queue": "demo.queue", "exchange": "demo.events", "routingKey": "pedido.*" }
```

## API del administrador Kafka

```text
POST   /api/kafka/topics                  { "name": "demo.events", "partitions": 3, "replicationFactor": 3, "configs": { "retention.ms": "604800000" } }
GET    /api/kafka/topics
PUT    /api/kafka/topics/{name}/configs   { "configs": { "retention.ms": "259200000" } }
PUT    /api/kafka/topics/{name}/partitions { "totalPartitions": 6 }
DELETE /api/kafka/topics/{name}
GET    /api/kafka/consumer-groups
```

La ampliación de particiones solo admite un total mayor que el actual; Kafka no permite reducirlas. No modifica el factor de replicación de un tópico existente.

## Evidencias EP3

1. Código de `RabbitTopologyConfig`, productores y tres `@RabbitListener`.
2. RabbitMQ Management mostrando `pedidos.events` (topic), `pedidos.dlx` (direct), tres queues y tres DLQ con bindings.
3. Logs de ACK exitoso y de NACK que termine en una DLQ.
4. Llamadas REST válidas e inválidas al administrador, probando la validación.
5. Compilación de cada microservicio y build del frontend.

Para forzar de forma controlada la demostración de reintentos/DLQ, crea o actualiza un pedido cuya descripción contenga `[FALLAR]` y apruébalo o recházalo. El listener correspondiente fallará tres veces y el mensaje aparecerá en su DLQ.

## Guion EP4

1. Mostrar login React/Cognito, token válido y petición exitosa por API Gateway.
2. Mostrar 401 con token ausente o inválido y 200 con token válido.
3. Mostrar backend, frontend y RDS desplegados; explicar que React sigue consumiendo el API Manager.
4. Levantar Docker Compose, mostrar `cluster_status` con dos nodos y ambas interfaces Management.
5. Crear/aprobar/rechazar un pedido y seguir los eventos hasta cada consumidor o DLQ.
6. Mostrar el administrador REST y justificar `topic` para eventos y `direct` para DLQ.
