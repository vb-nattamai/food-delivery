/**
 * Order event handler
 *
 * Delivers notifications for an order event via:
 *   - Twilio SMS  (customer phone)
 *   - SendGrid email (customer email)
 *
 * Idempotency: a processed Set (in-process, swap for Redis in production)
 * guards against duplicate message delivery on re-queue.
 */

import sgMail from "@sendgrid/mail";
import twilio from "twilio";

// ─── Config ───────────────────────────────────────────────────────────────────

const TWILIO_ACCOUNT_SID = process.env.TWILIO_ACCOUNT_SID ?? "";
const TWILIO_AUTH_TOKEN = process.env.TWILIO_AUTH_TOKEN ?? "";
const TWILIO_FROM_NUMBER = process.env.TWILIO_FROM_NUMBER ?? "";

const SENDGRID_API_KEY = process.env.SENDGRID_API_KEY ?? "";
const SENDGRID_FROM_EMAIL = process.env.SENDGRID_FROM_EMAIL ?? "noreply@fooddelivery.example.com";
const SENDGRID_FROM_NAME = process.env.SENDGRID_FROM_NAME ?? "Food Delivery";

// ─── Clients ──────────────────────────────────────────────────────────────────

sgMail.setApiKey(SENDGRID_API_KEY);
const twilioClient = twilio(TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN);

// ─── Types ────────────────────────────────────────────────────────────────────

export interface OrderEvent {
  id: string;
  customerId: string;
  restaurantId: string;
  status: string;
  totalAmount: number;
  /** Optional — populated by customer profile service in a full system */
  customerPhone?: string;
  customerEmail?: string;
  customerName?: string;
}

// ─── Idempotency ─────────────────────────────────────────────────────────────

/**
 * Tracks (orderId, status) pairs that have already been processed.
 * In production, replace with a Redis SET with a TTL.
 */
export const processedEvents = new Set<string>();

function makeIdempotencyKey(orderId: string, status: string): string {
  return `${orderId}:${status}`;
}

// ─── Logging ──────────────────────────────────────────────────────────────────

/**
 * Reduces a caught error to its name, code and status. Messages, stacks and
 * response bodies are left out because they can repeat a phone number or email.
 */
export function describeError(err: unknown): string {
  const { name, code, status } = (err ?? {}) as Record<string, unknown>;
  return Object.entries({ name, code, status })
    .filter(([, value]) => value !== undefined)
    .map(([field, value]) => `${field}=${value}`)
    .join(" ");
}

// ─── Notification logic ───────────────────────────────────────────────────────

export function buildMessage(event: OrderEvent): string {
  const statusMessages: Record<string, string> = {
    PENDING: "Your order has been placed and is awaiting confirmation.",
    ACCEPTED: "Great news! The restaurant has accepted your order.",
    PREPARING: "The kitchen is preparing your order.",
    READY_FOR_PICKUP: "Your order is ready and waiting for a driver.",
    IN_TRANSIT: "Your order is on its way!",
    DELIVERED: "Your order has been delivered. Enjoy your meal!",
    CANCELLED: "Your order has been cancelled.",
    REFUNDED: "Your refund has been initiated. It may take 3-5 business days.",
  };
  return statusMessages[event.status] ?? `Order status updated to: ${event.status}`;
}

async function sendSMS(event: OrderEvent, message: string): Promise<void> {
  if (!event.customerPhone) return;
  try {
    await twilioClient.messages.create({
      body: message,
      from: TWILIO_FROM_NUMBER,
      to: event.customerPhone,
    });
    console.log(`[SMS] Sent for order ${event.id}`);
  } catch (err) {
    console.error(`[SMS] Failed for order ${event.id}: ${describeError(err)}`);
  }
}

async function sendEmail(event: OrderEvent, message: string): Promise<void> {
  if (!event.customerEmail) return;
  try {
    await sgMail.send({
      to: event.customerEmail,
      from: { email: SENDGRID_FROM_EMAIL, name: SENDGRID_FROM_NAME },
      subject: `Order Update — ${event.status}`,
      text: message,
      html: `<p>${message}</p><p>Order ID: <strong>${event.id}</strong></p>`,
    });
    console.log(`[Email] Sent for order ${event.id}`);
  } catch (err) {
    console.error(`[Email] Failed for order ${event.id}: ${describeError(err)}`);
  }
}

export async function handleOrderEvent(
  routingKey: string,
  event: OrderEvent
): Promise<void> {
  const key = makeIdempotencyKey(event.id, event.status);

  if (processedEvents.has(key)) {
    console.log(`[Dedup] Skipping already-processed event: ${key}`);
    return;
  }

  processedEvents.add(key);

  const message = buildMessage(event);
  console.log(`[Event] ${routingKey} | order=${event.id} status=${event.status}`);

  await Promise.allSettled([sendSMS(event, message), sendEmail(event, message)]);
}
