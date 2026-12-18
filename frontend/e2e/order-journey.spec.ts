import { expect, test, type Page } from '@playwright/test';

/**
 * One order from a new customer's first visit to its delivery, through the real services:
 * registration, cart, checkout, the simulated payment, and the warehouse's steps in the admin area.
 * Screenshots of each stage are attached to the report.
 */

const adminEmail = process.env.E2E_ADMIN_EMAIL;
const adminPassword = process.env.E2E_ADMIN_PASSWORD;

async function snapshot(page: Page, name: string) {
  await test.info().attach(name, { body: await page.screenshot({ fullPage: true }), contentType: 'image/png' });
}

/** Reloads until the assertion holds: some pages show events that arrive after they load. */
async function eventually(page: Page, check: () => Promise<void>, timeout = 90_000) {
  await expect(async () => {
    await page.reload();
    await check();
  }).toPass({ timeout, intervals: [1_000, 2_000, 3_000] });
}

test('a new customer orders, pays, and follows the order to delivery', async ({ browser }) => {
  test.skip(!adminEmail || !adminPassword, 'Set E2E_ADMIN_EMAIL and E2E_ADMIN_PASSWORD (see .env).');

  const customer = await (await browser.newContext()).newPage();
  const admin = await (await browser.newContext()).newPage();
  const email = `e2e-${Date.now()}@example.com`;
  const tracking = `1Z${Date.now()}`;

  await test.step('register', async () => {
    await customer.goto('/register');
    await customer.getByLabel('Full name').fill('Grace Hopper');
    await customer.getByLabel('Email').fill(email);
    await customer.getByLabel('Password').fill('a long and memorable passphrase');
    await customer.getByRole('button', { name: 'Create account' }).click();
    await expect(customer.getByRole('link', { name: 'Sign in' })).toHaveCount(0);
  });

  await test.step('add a product to the cart', async () => {
    await customer.goto('/products');
    await customer.getByRole('link', { name: /Stoneware Mug/ }).first().click();
    await expect(customer.getByRole('heading', { level: 1, name: 'Stoneware Mug' })).toBeVisible();
    await customer.getByRole('button', { name: 'Add to cart' }).click();
    // A page load would abandon the request, so wait for its answer and stay in the application.
    await expect(customer.getByText('Stoneware Mug added to your cart.')).toBeVisible();
    await customer.getByRole('link', { name: /^Cart/ }).click();
    await expect(customer.getByText('Stoneware Mug').first()).toBeVisible();
    await snapshot(customer, 'cart');
    await customer.getByRole('link', { name: 'Check out' }).click();
  });

  let orderId = '';
  await test.step('check out', async () => {
    await expect(customer.getByRole('heading', { name: 'Checkout' })).toBeVisible();
    await expect(customer.getByLabel('Email for order updates')).toHaveValue(email);
    await customer.getByLabel('Full name').fill('Grace Hopper');
    await customer.getByLabel('Address', { exact: true }).fill('1 Harbour Street');
    await customer.getByLabel('City').fill('Arlington');
    await customer.getByLabel('Postal code').fill('22201');
    await customer.getByLabel('Country').selectOption('US');
    await snapshot(customer, 'checkout');
    await customer.getByRole('button', { name: 'Place order' }).click();
    await customer.waitForURL(/\/orders\/[^/]+\/payment$/);
    orderId = customer.url().split('/').at(-2)!;
  });

  await test.step('pay with the simulator', async () => {
    const pay = customer.getByRole('button', { name: /^Pay / });
    await expect(pay).toBeEnabled({ timeout: 60_000 });
    await customer.getByLabel('Simulated outcome').selectOption('APPROVE');
    await pay.click();
    await expect(customer.getByText('Thank you. Your order is confirmed.')).toBeVisible({ timeout: 60_000 });
    await snapshot(customer, 'payment-confirmed');
  });

  await test.step('the warehouse picks, packs, ships and delivers', async () => {
    await admin.goto('/sign-in?next=/admin');
    await admin.getByLabel('Email').fill(adminEmail!);
    await admin.getByLabel('Password').fill(adminPassword!);
    await admin.getByRole('button', { name: 'Sign in' }).click();
    await expect(admin.getByRole('link', { name: 'Fulfillment' })).toBeVisible();

    await admin.goto(`/admin/orders/${orderId}`);
    const assigned = admin.locator('a[href^="/admin/fulfillment?open="]');
    await eventually(admin, () => expect(assigned).toBeVisible({ timeout: 5_000 }));
    await assigned.click();

    await admin.getByRole('button', { name: 'Start picking' }).click();
    await admin.getByRole('button', { name: 'Mark as packed' }).click();
    await admin.getByLabel('Carrier').fill('UPS');
    await admin.getByLabel('Tracking number').fill(tracking);
    await admin.getByRole('button', { name: 'Mark as shipped' }).click();
    await admin.getByRole('button', { name: 'Mark as delivered' }).click();
    await expect(admin.getByRole('button', { name: 'Mark as delivered' })).toHaveCount(0);
    await snapshot(admin, 'admin-fulfillment');
  });

  await test.step('the customer sees the delivery', async () => {
    await customer.goto(`/account/orders/${orderId}`);
    await eventually(customer, () => expect(customer.getByText(tracking)).toBeVisible({ timeout: 5_000 }));
    // The newest entry of the history is the delivery.
    const latest = customer.getByRole('list', { name: 'Order history' }).getByRole('listitem').first();
    await eventually(customer, () => expect(latest).toContainText('Delivered', { timeout: 5_000 }));
    await expect(customer.getByRole('button', { name: /Cancel/ })).toHaveCount(0);
    await snapshot(customer, 'tracking-delivered');
  });
});

test('a declined payment can be tried again', async ({ page }) => {
  await page.goto('/register');
  await page.getByLabel('Full name').fill('Alan Turing');
  await page.getByLabel('Email').fill(`e2e-decline-${Date.now()}@example.com`);
  await page.getByLabel('Password').fill('another long memorable passphrase');
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('link', { name: 'Sign in' })).toHaveCount(0);

  await page.goto('/products');
  await page.getByRole('link', { name: /Dotted Notebook/ }).first().click();
  await page.getByRole('button', { name: 'Add to cart' }).click();
  await expect(page.getByText('Dotted Notebook added to your cart.')).toBeVisible();
  await page.getByRole('link', { name: /^Cart/ }).click();
  await page.getByRole('link', { name: 'Check out' }).click();
  await page.getByLabel('Full name').fill('Alan Turing');
  await page.getByLabel('Address', { exact: true }).fill('2 Bletchley Road');
  await page.getByLabel('City').fill('Arlington');
  await page.getByLabel('Postal code').fill('22201');
  await page.getByRole('button', { name: 'Place order' }).click();
  await page.waitForURL(/\/payment$/);

  const pay = page.getByRole('button', { name: /^Pay / });
  await expect(pay).toBeEnabled({ timeout: 60_000 });
  await page.getByLabel('Simulated outcome').selectOption('DECLINE');
  await pay.click();
  await expect(page.getByText('The payment was declined')).toBeVisible();
  await snapshot(page, 'payment-declined');

  await page.getByLabel('Simulated outcome').selectOption('APPROVE');
  await pay.click();
  await expect(page.getByText('Thank you. Your order is confirmed.')).toBeVisible({ timeout: 60_000 });
});
