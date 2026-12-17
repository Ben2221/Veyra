# ADR 0009: A payment provider interface, with a simulator first

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

The brief asks for Razorpay or Stripe in test mode. Tests and a clean checkout must also work without an account or internet access. The project owner has no test account and decided to build only the simulator for now.

## Decision

The Payment Service talks to a `PaymentProvider` interface. Its only implementation so far is for `services/payment-simulator`, a separate process that is called over HTTP and sends signed webhooks through the public endpoint. It can decline a payment, lose or repeat a webhook, and reject a refund.

The provider is always the authority on whether a payment succeeded.

The service has no default provider, and refuses to start if the simulator is configured with the production profile.

## Consequences

- Failure scenarios can be repeated exactly in automated tests.
- **The brief's requirement of a real sandbox is still open.** Nothing has been run against a real provider, so the interface is only an assumption about how one behaves. It needs creating, reading, cancelling and refunding a payment, idempotency keys, and webhooks that carry our own reference.
- Veyra cannot take payments in production until an adapter exists.
- To add one: implement the interface, select it in `ProviderConfiguration`, and run `PaymentIT` against it as far as its test mode allows. Check first how it cancels an open payment, because the handling of timeouts depends on that. Stripe does not accept new accounts freely in every country; Razorpay is the alternative.
