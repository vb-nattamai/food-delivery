/**
 * Integration tests for the Notification Service handler logic.
 *
 * These tests exercise `handleOrderEvent` and the RabbitMQ consumer callback
 * within the process, using Jest mocks to replace Twilio, SendGrid and RabbitMQ
 * so no external calls are made.
 */

jest.mock("twilio", () => {
  const mockCreate = jest.fn().mockResolvedValue({ sid: "SM_test_123" });
  return jest.fn(() => ({ messages: { create: mockCreate } }));
});

jest.mock("@sendgrid/mail", () => ({
  setApiKey: jest.fn(),
  send: jest.fn().mockResolvedValue([{ statusCode: 202 }]),
}));

jest.mock("amqplib", () => ({
  connect: jest.fn(),
}));

import { inspect } from "util";
import sgMail from "@sendgrid/mail";
import * as amqp from "amqplib";
import twilio from "twilio";
import { buildMessage, handleOrderEvent, OrderEvent, processedEvents } from "./handler";

const twilioInstance = (twilio as unknown as jest.Mock)();

// ─── Test data ────────────────────────────────────────────────────────────────

const PHONE = "+1-555-9876";
const EMAIL = "customer@example.com";

function makeEvent(overrides: Partial<OrderEvent> = {}): OrderEvent {
  return {
    id: "order-001",
    customerId: "cust-111",
    restaurantId: "rest-222",
    status: "PENDING",
    totalAmount: 25.0,
    customerPhone: PHONE,
    customerEmail: EMAIL,
    ...overrides,
  };
}

// ─── Log capture ──────────────────────────────────────────────────────────────

const silence = (method: "log" | "error") =>
  jest.spyOn(console, method).mockImplementation(() => {});

let logSpy: ReturnType<typeof silence>;
let errorSpy: ReturnType<typeof silence>;

/** Every argument of every log call, including the contents of any objects. */
function allLogOutput(): string {
  return inspect([...logSpy.mock.calls, ...errorSpy.mock.calls], { depth: null });
}

function logLine(spy: ReturnType<typeof silence>, prefix: string): string {
  const call = spy.mock.calls.find((args: unknown[]) => String(args[0]).startsWith(prefix));
  return call ? call.join(" ") : "";
}

// ─── Tests ────────────────────────────────────────────────────────────────────

beforeEach(() => {
  processedEvents.clear();
  jest.clearAllMocks();
  logSpy = silence("log");
  errorSpy = silence("error");
});

afterEach(() => {
  logSpy.mockRestore();
  errorSpy.mockRestore();
});

describe("buildMessage", () => {
  it.each([
    ["PENDING", "Your order has been placed and is awaiting confirmation."],
    ["ACCEPTED", "Great news! The restaurant has accepted your order."],
    ["PREPARING", "The kitchen is preparing your order."],
    ["READY_FOR_PICKUP", "Your order is ready and waiting for a driver."],
    ["IN_TRANSIT", "Your order is on its way!"],
    ["DELIVERED", "Your order has been delivered. Enjoy your meal!"],
    ["CANCELLED", "Your order has been cancelled."],
    ["REFUNDED", "Your refund has been initiated. It may take 3-5 business days."],
  ])("status %s has message %s", (status, message) => {
    expect(buildMessage(makeEvent({ status }))).toBe(message);
  });

  it("returns fallback message for unknown status", () => {
    const event = makeEvent({ status: "UNKNOWN_STATUS" });
    expect(buildMessage(event)).toBe("Order status updated to: UNKNOWN_STATUS");
  });
});

describe("handleOrderEvent — SMS", () => {
  it("sends SMS when customerPhone is present", async () => {
    const event = makeEvent({ status: "ACCEPTED" });
    await handleOrderEvent("order.accepted", event);
    expect(twilioInstance.messages.create).toHaveBeenCalledTimes(1);
    expect(twilioInstance.messages.create).toHaveBeenCalledWith(
      expect.objectContaining({
        to: PHONE,
        body: "Great news! The restaurant has accepted your order.",
      })
    );
  });

  it("does NOT send SMS when customerPhone is missing", async () => {
    const event = makeEvent({ status: "ACCEPTED", customerPhone: undefined });
    await handleOrderEvent("order.accepted", event);
    expect(twilioInstance.messages.create).not.toHaveBeenCalled();
  });
});

describe("handleOrderEvent — Email", () => {
  it("sends email when customerEmail is present", async () => {
    const event = makeEvent({ status: "ACCEPTED" });
    await handleOrderEvent("order.accepted", event);
    expect(sgMail.send).toHaveBeenCalledTimes(1);
    expect(sgMail.send).toHaveBeenCalledWith(
      expect.objectContaining({
        to: EMAIL,
        subject: "Order Update — ACCEPTED",
        text: "Great news! The restaurant has accepted your order.",
        html: expect.stringContaining("Order ID: <strong>order-001</strong>"),
      })
    );
  });

  it("does NOT send email when customerEmail is missing", async () => {
    const event = makeEvent({ status: "DELIVERED", customerEmail: undefined });
    await handleOrderEvent("order.delivered", event);
    expect(sgMail.send).not.toHaveBeenCalled();
  });
});

describe("handleOrderEvent — logging", () => {
  it("does not log the recipients after successful sends", async () => {
    await handleOrderEvent("order.accepted", makeEvent({ status: "ACCEPTED" }));

    expect(logLine(logSpy, "[SMS]")).toContain("order-001");
    expect(logLine(logSpy, "[Email]")).toContain("order-001");
    expect(allLogOutput()).not.toContain(PHONE);
    expect(allLogOutput()).not.toContain(EMAIL);
  });

  it("logs only code and status when Twilio rejects, and still sends the email", async () => {
    twilioInstance.messages.create.mockRejectedValueOnce(
      Object.assign(new Error(`The 'To' number ${PHONE} is not valid`), {
        status: 400,
        code: 21211,
      })
    );

    await expect(handleOrderEvent("order.accepted", makeEvent())).resolves.toBeUndefined();

    expect(sgMail.send).toHaveBeenCalledTimes(1);
    const line = logLine(errorSpy, "[SMS]");
    expect(line).toContain("order-001");
    expect(line).toContain("400");
    expect(line).toContain("21211");
    expect(allLogOutput()).not.toContain(PHONE);
    expect(allLogOutput()).not.toContain(EMAIL);
  });

  it("logs only the code when SendGrid rejects, and still sends the SMS", async () => {
    (sgMail.send as jest.Mock).mockRejectedValueOnce(
      Object.assign(new Error(`Bad Request for ${EMAIL}`), {
        code: 400,
        response: { body: { errors: [{ message: `${EMAIL} is invalid` }] } },
      })
    );

    await expect(handleOrderEvent("order.accepted", makeEvent())).resolves.toBeUndefined();

    expect(twilioInstance.messages.create).toHaveBeenCalledTimes(1);
    const line = logLine(errorSpy, "[Email]");
    expect(line).toContain("order-001");
    expect(line).toContain("400");
    expect(allLogOutput()).not.toContain(EMAIL);
    expect(allLogOutput()).not.toContain(PHONE);
  });
});

describe("handleOrderEvent — idempotency", () => {
  it("processes each (orderId, status) pair only once", async () => {
    const event = makeEvent({ id: "order-idem-1", status: "IN_TRANSIT" });
    await handleOrderEvent("order.in_transit", event);
    await handleOrderEvent("order.in_transit", event); // duplicate
    await handleOrderEvent("order.in_transit", event); // duplicate

    expect(sgMail.send).toHaveBeenCalledTimes(1);
    expect(twilioInstance.messages.create).toHaveBeenCalledTimes(1);
  });

  it("processes same order at different statuses independently", async () => {
    const orderId = "order-multi-status";
    await handleOrderEvent("order.pending", makeEvent({ id: orderId, status: "PENDING" }));
    await handleOrderEvent("order.accepted", makeEvent({ id: orderId, status: "ACCEPTED" }));
    await handleOrderEvent("order.delivered", makeEvent({ id: orderId, status: "DELIVERED" }));

    expect(sgMail.send).toHaveBeenCalledTimes(3);
    expect(twilioInstance.messages.create).toHaveBeenCalledTimes(3);
  });
});

describe("handleOrderEvent — full lifecycle", () => {
  const statuses = ["PENDING", "ACCEPTED", "PREPARING", "READY_FOR_PICKUP", "IN_TRANSIT", "DELIVERED"];

  it("sends notifications for every order lifecycle event", async () => {
    for (const status of statuses) {
      const event = makeEvent({ id: `lifecycle-order-${status}`, status });
      await handleOrderEvent(`order.${status.toLowerCase()}`, event);
    }
    expect(sgMail.send).toHaveBeenCalledTimes(statuses.length);
    expect(twilioInstance.messages.create).toHaveBeenCalledTimes(statuses.length);
  });
});

describe("handleOrderEvent — cancellation and refund", () => {
  it("sends cancellation notification with correct message", async () => {
    const event = makeEvent({ id: "order-cancel-1", status: "CANCELLED" });
    await handleOrderEvent("order.cancelled", event);
    expect(sgMail.send).toHaveBeenCalledWith(
      expect.objectContaining({ subject: "Order Update — CANCELLED" })
    );
  });

  it("sends refund notification with correct message", async () => {
    const event = makeEvent({ id: "order-refund-1", status: "REFUNDED" });
    await handleOrderEvent("order.refunded", event);
    const call = (sgMail.send as jest.Mock).mock.calls[0][0];
    expect(call.text).toContain("refund");
  });
});

describe("RabbitMQ consumer", () => {
  const channel = {
    assertExchange: jest.fn(),
    assertQueue: jest.fn(),
    bindQueue: jest.fn(),
    prefetch: jest.fn(),
    consume: jest.fn(),
    ack: jest.fn(),
    nack: jest.fn(),
  };
  let onMessage: (msg: unknown) => Promise<void>;

  function makeMessage(body: string) {
    return { content: Buffer.from(body), fields: { routingKey: "order.accepted" } };
  }

  beforeAll(async () => {
    channel.assertQueue.mockResolvedValue({ queue: "notification-service.order-events" });
    (amqp.connect as jest.Mock).mockResolvedValue({
      createChannel: jest.fn().mockResolvedValue(channel),
      close: jest.fn(),
    });
    const startupLog = silence("log");

    await import("./index");
    await new Promise((resolve) => setImmediate(resolve));

    startupLog.mockRestore();
    // Captured here because clearAllMocks wipes the recorded calls before each test.
    onMessage = channel.consume.mock.calls[0][1];
  });

  it("acks a valid event", async () => {
    const msg = makeMessage(JSON.stringify(makeEvent({ status: "ACCEPTED" })));

    await onMessage(msg);

    expect(channel.ack).toHaveBeenCalledWith(msg);
    expect(channel.nack).not.toHaveBeenCalled();
    expect(allLogOutput()).not.toContain(PHONE);
    expect(allLogOutput()).not.toContain(EMAIL);
  });

  it("nacks invalid JSON without logging its content", async () => {
    const msg = makeMessage(`${EMAIL} is not JSON`);

    await onMessage(msg);

    expect(channel.nack).toHaveBeenCalledWith(msg, false, false);
    expect(channel.ack).not.toHaveBeenCalled();
    expect(logLine(errorSpy, "[Consumer]")).toContain("SyntaxError");
    expect(allLogOutput()).not.toContain(EMAIL);
  });
});
