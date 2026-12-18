import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { cart as cartApi } from '../lib/api/endpoints';
import type { Cart } from '../lib/api/types';
import { useAuth } from '../lib/auth';

export const cartKey = ['cart'] as const;

/** The signed-in customer's cart. Visitors have none: the cart lives on the server, per account. */
export function useCart() {
  const { session } = useAuth();
  return useQuery({
    queryKey: cartKey,
    queryFn: cartApi.get,
    enabled: session.status === 'signed-in',
    staleTime: 10_000,
  });
}

export function cartCount(cart: Cart | undefined): number {
  return cart?.items.reduce((sum, item) => sum + item.quantity, 0) ?? 0;
}

/** Every cart change returns the whole cart, which replaces the cached one. */
export function useCartMutations() {
  const queryClient = useQueryClient();
  const onSuccess = (cart: Cart) => queryClient.setQueryData(cartKey, cart);
  return {
    add: useMutation({ mutationFn: (v: { sku: string; quantity: number }) => cartApi.add(v.sku, v.quantity), onSuccess }),
    setQuantity: useMutation({
      mutationFn: (v: { sku: string; quantity: number }) => cartApi.setQuantity(v.sku, v.quantity),
      onSuccess,
    }),
    remove: useMutation({ mutationFn: (sku: string) => cartApi.remove(sku), onSuccess }),
  };
}
