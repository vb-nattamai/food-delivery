/**
 * Notification Service
 *
 * Consumes order.* events from RabbitMQ and passes them to the handler in
 * ./handler, which delivers the SMS and email notifications.
 */

// Must stay first: ./handler reads its configuration from the environment on import.
import "dotenv/config";
import * as amqp from "amqplib";
import { describeError, handleOrderEvent, OrderEvent } from "./handler";

// ─── Config ───────────────────────────────────────────────────────────────────

const RABBITMQ_URL =
  process.env.RABBITMQ_URL ?? "amqp://guest:guest@localhost:5672/";
const EXCHANGE = "order.events";
const QUEUE = "notification-service.order-events";
const BINDING_PATTERN = "order.*";

// ─── RabbitMQ consumer ────────────────────────────────────────────────────────

async function startConsumer(): Promise<void> {
  const connection = await amqp.connect(RABBITMQ_URL);
  const channel = await connection.createChannel();

  await channel.assertExchange(EXCHANGE, "topic", { durable: true });
  const { queue } = await channel.assertQueue(QUEUE, { durable: true });
  await channel.bindQueue(queue, EXCHANGE, BINDING_PATTERN);

  channel.prefetch(10);

  console.log(`[RabbitMQ] Listening on exchange="${EXCHANGE}" pattern="${BINDING_PATTERN}"`);

  channel.consume(queue, async (msg) => {
    if (!msg) return;

    try {
      const event: OrderEvent = JSON.parse(msg.content.toString());
      await handleOrderEvent(msg.fields.routingKey, event);
      channel.ack(msg);
    } catch (err) {
      console.error(`[Consumer] Failed to process message: ${describeError(err)}`);
      // Nack without requeue to avoid poison-message loops; use DLX in production
      channel.nack(msg, false, false);
    }
  });

  // Graceful shutdown
  const shutdown = async (signal: string): Promise<void> => {
    console.log(`[Shutdown] Received ${signal}, closing…`);
    await channel.close();
    await connection.close();
    process.exit(0);
  };

  process.on("SIGINT", () => shutdown("SIGINT"));
  process.on("SIGTERM", () => shutdown("SIGTERM"));
}

// ─── Entry point ──────────────────────────────────────────────────────────────

startConsumer().catch((err) => {
  console.error("Fatal error:", err);
  process.exit(1);
});
