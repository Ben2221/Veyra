# ADR 0009: Stripe test mode and a simulated provider

- **Status:** Proposed
- **Date:** 2026-12-16

## Context

The brief allows Razorpay or Stripe in test mode. Tests and a clean checkout must also work without an account or internet access.

## Decision

A `PaymentProvider` interface with two implementations: Stripe in test mode, and a local simulator. The simulator sends signed webhooks through the same endpoint, and can be told to delay, repeat or fail them. The provider is always the authority on whether a payment succeeded.

## Consequences

- Failure scenarios can be repeated exactly in automated tests.
- The simulator must never run in production. The service will refuse to start if it is configured with the production profile.
- Stripe does not accept new accounts freely in every country. If that applies, Razorpay can implement the same interface. The timeout handling depends on being able to cancel a payment at the provider, so check how Razorpay supports that first. Confirm the choice before Phase 5.
