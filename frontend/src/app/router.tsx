import { createBrowserRouter } from 'react-router';
import { RequireAuth, RequireRole } from './guards';
import { RouteError } from './RouteError';
import { NotFoundPage } from './NotFoundPage';
import { StoreLayout } from '../store/StoreLayout';
import { HomePage } from '../store/pages/HomePage';
import { CataloguePage } from '../store/pages/CataloguePage';
import { ProductPage } from '../store/pages/ProductPage';
import { SignInPage, RegisterPage } from '../store/pages/AuthPages';

// The storefront loads with the page; the admin area and the signed-in pages load when visited.
const page = <T,>(load: () => Promise<T>, pick: (module: T) => React.ComponentType) => async () => ({
  Component: pick(await load()),
});

export const routes = [
  {
    element: <StoreLayout />,
    errorElement: <RouteError />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'products', element: <CataloguePage mode="browse" /> },
      { path: 'search', element: <CataloguePage mode="search" /> },
      { path: 'products/:id', element: <ProductPage /> },
      { path: 'sign-in', element: <SignInPage /> },
      { path: 'register', element: <RegisterPage /> },
      {
        element: <RequireAuth />,
        children: [
          { path: 'cart', lazy: page(() => import('../store/pages/CartPage'), (m) => m.CartPage) },
          { path: 'checkout', lazy: page(() => import('../store/pages/CheckoutPage'), (m) => m.CheckoutPage) },
          { path: 'orders/:id/payment', lazy: page(() => import('../store/pages/PaymentPage'), (m) => m.PaymentPage) },
          { path: 'account', lazy: page(() => import('../store/pages/ProfilePage'), (m) => m.ProfilePage) },
          { path: 'account/orders', lazy: page(() => import('../store/pages/OrdersPage'), (m) => m.OrdersPage) },
          {
            path: 'account/orders/:id',
            lazy: page(() => import('../store/pages/OrderTrackingPage'), (m) => m.OrderTrackingPage),
          },
        ],
      },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
  {
    path: 'admin',
    element: <RequireRole roles={['ADMIN', 'WAREHOUSE_MANAGER']} />,
    errorElement: <RouteError />,
    children: [
      {
        lazy: page(() => import('../admin/AdminLayout'), (m) => m.AdminLayout),
        children: [
          { index: true, lazy: page(() => import('../admin/pages/OverviewPage'), (m) => m.OverviewPage) },
          { path: 'analytics', lazy: page(() => import('../admin/pages/AnalyticsPage'), (m) => m.AnalyticsPage) },
          { path: 'products', lazy: page(() => import('../admin/pages/ProductsPage'), (m) => m.ProductsPage) },
          {
            path: 'products/:id',
            lazy: page(() => import('../admin/pages/ProductEditPage'), (m) => m.ProductEditPage),
          },
          { path: 'categories', lazy: page(() => import('../admin/pages/CategoriesPage'), (m) => m.CategoriesPage) },
          { path: 'orders', lazy: page(() => import('../admin/pages/OrdersPage'), (m) => m.AdminOrdersPage) },
          { path: 'orders/:id', lazy: page(() => import('../admin/pages/OrderPage'), (m) => m.AdminOrderPage) },
          {
            path: 'fulfillment',
            lazy: page(() => import('../admin/pages/FulfillmentPage'), (m) => m.FulfillmentPage),
          },
          { path: 'inventory', lazy: page(() => import('../admin/pages/InventoryPage'), (m) => m.InventoryPage) },
          { path: 'warehouses', lazy: page(() => import('../admin/pages/WarehousesPage'), (m) => m.WarehousesPage) },
          { path: 'customers', lazy: page(() => import('../admin/pages/CustomersPage'), (m) => m.CustomersPage) },
          {
            path: 'customers/:id',
            lazy: page(() => import('../admin/pages/CustomerPage'), (m) => m.CustomerPage),
          },
          { path: 'payments', lazy: page(() => import('../admin/pages/PaymentsPage'), (m) => m.PaymentsPage) },
          { path: 'refunds', lazy: page(() => import('../admin/pages/RefundsPage'), (m) => m.RefundsPage) },
          {
            path: 'notifications',
            lazy: page(() => import('../admin/pages/NotificationsPage'), (m) => m.NotificationsPage),
          },
          { path: '*', element: <NotFoundPage /> },
        ],
      },
    ],
  },
];

export const router = createBrowserRouter(routes);
