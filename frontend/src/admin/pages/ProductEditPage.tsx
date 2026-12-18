import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { ApiError } from '../../lib/api/client';
import { admin } from '../../lib/api/endpoints';
import type { ProductDetail, ProductRequest, ProductStatus } from '../../lib/api/types';
import { minorToText, parseMinor } from '../../lib/format';
import { useDocumentTitle } from '../../lib/use-document-title';
import { PlusIcon, TrashIcon } from '../../components/icons';
import { ProductImage } from '../../components/product-image';
import { useToast } from '../../components/toast';
import {
  Alert,
  Button,
  Card,
  CardHeader,
  ErrorState,
  Field,
  FormError,
  Input,
  LoadingBlock,
  PageHeader,
  Select,
  Textarea,
} from '../../components/ui';
import { useCategories } from '../../store/catalog';
import { ProductStatusBadge } from './ProductsPage';

interface VariantRow {
  key: string;
  sku: string;
  name: string;
  price: string;
  saved: boolean;
}

interface ImageRow {
  key: string;
  url: string;
  altText: string;
}

let rowKey = 0;
const nextKey = () => `row-${++rowKey}`;

export function ProductEditPage() {
  const { id = 'new' } = useParams();
  const isNew = id === 'new';
  const product = useQuery({ queryKey: ['admin', 'product', id], queryFn: () => admin.product(id), enabled: !isNew });
  useDocumentTitle(isNew ? 'New product' : product.data?.name);

  if (!isNew && product.isPending) return <Card><LoadingBlock rows={8} /></Card>;
  if (!isNew && product.isError) return <Card><ErrorState error={product.error} onRetry={() => product.refetch()} /></Card>;
  // A new key after a reload, so the form starts again from the saved product.
  return <ProductForm key={product.data ? `${product.data.id}-${product.data.version}` : 'new'} product={product.data ?? null} />;
}

function ProductForm({ product }: { product: ProductDetail | null }) {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const categories = useCategories();
  const [name, setName] = useState(product?.name ?? '');
  const [description, setDescription] = useState(product?.description ?? '');
  const [categoryId, setCategoryId] = useState(product?.category.id ?? '');
  const [status, setStatus] = useState<ProductStatus>(product?.status ?? 'DRAFT');
  const [currency, setCurrency] = useState(product?.variants[0]?.price.currency ?? 'USD');
  const [variants, setVariants] = useState<VariantRow[]>(
    product?.variants.map((variant) => ({
      key: nextKey(),
      sku: variant.sku,
      name: variant.name,
      price: minorToText(variant.price.amountMinor),
      saved: true,
    })) ?? [{ key: nextKey(), sku: '', name: 'Standard', price: '', saved: false }],
  );
  const [images, setImages] = useState<ImageRow[]>(
    product?.images.map((image) => ({ key: nextKey(), url: image.url, altText: image.altText })) ?? [],
  );

  const pricesValid = variants.every((variant) => parseMinor(variant.price) !== null);

  const save = useMutation({
    mutationFn: () => {
      const body: ProductRequest = {
        version: product?.version ?? null,
        categoryId,
        name: name.trim(),
        description: description.trim(),
        status,
        currency: currency.trim().toUpperCase(),
        variants: variants.map((variant) => ({
          sku: variant.sku.trim().toUpperCase(),
          name: variant.name.trim(),
          priceMinor: parseMinor(variant.price) ?? 0,
        })),
        images: images.filter((image) => image.url.trim()).map((image) => ({ url: image.url.trim(), altText: image.altText.trim() })),
      };
      return product ? admin.updateProduct(product.id, body) : admin.createProduct(body);
    },
    onSuccess: (saved) => {
      queryClient.setQueryData(['admin', 'product', saved.id], saved);
      void queryClient.invalidateQueries({ queryKey: ['admin', 'products'] });
      void queryClient.invalidateQueries({ queryKey: ['products'] });
      void queryClient.invalidateQueries({ queryKey: ['product', saved.id] });
      toast.success(product ? 'Product saved.' : 'Product created.');
      if (!product) navigate(`/admin/products/${saved.id}`, { replace: true });
    },
  });

  const archive = useMutation({
    mutationFn: () => admin.archiveProduct(product!.id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['admin'] });
      void queryClient.invalidateQueries({ queryKey: ['products'] });
      toast.success('Product archived.');
      navigate('/admin/products');
    },
  });

  const problem = save.error instanceof ApiError ? save.error : null;
  const conflict = problem?.code === 'VERSION_CONFLICT';
  const submit = (event: FormEvent) => {
    event.preventDefault();
    save.mutate();
  };
  const updateVariant = (key: string, change: Partial<VariantRow>) =>
    setVariants((rows) => rows.map((row) => (row.key === key ? { ...row, ...change } : row)));
  const updateImage = (key: string, change: Partial<ImageRow>) =>
    setImages((rows) => rows.map((row) => (row.key === key ? { ...row, ...change } : row)));

  return (
    <form onSubmit={submit} noValidate>
      <PageHeader
        eyebrow={<Link to="/admin/products" className="hover:text-ink">Products</Link>}
        title={product ? product.name : 'New product'}
        description={product ? <span className="inline-flex items-center gap-2"><ProductStatusBadge status={product.status} /> Version {product.version}</span> : 'Starts as a draft. Customers see it once it is active.'}
        actions={
          <>
            {product && product.status !== 'ARCHIVED' && (
              <Button variant="danger" onClick={() => archive.mutate()} loading={archive.isPending}>
                Archive
              </Button>
            )}
            <Button type="submit" variant="primary" loading={save.isPending} disabled={!name.trim() || !categoryId || !pricesValid}>
              {product ? 'Save changes' : 'Create product'}
            </Button>
          </>
        }
      />

      <div className="space-y-4">
        {conflict ? (
          <Alert tone="warning" title="Someone else changed this product">
            Your changes were not saved.{' '}
            <button
              type="button"
              className="font-medium text-ink underline underline-offset-4"
              onClick={() => queryClient.invalidateQueries({ queryKey: ['admin', 'product', product?.id] })}
            >
              Load their version
            </button>{' '}
            and make your changes again.
          </Alert>
        ) : problem ? (
          <FormError error={problem.fieldErrors.length ? new ApiError({ ...problem, detail: 'Some fields need attention.' }) : problem} />
        ) : null}
        {archive.isError && <FormError error={archive.error} />}
      </div>

      <div className="mt-4 grid gap-6 xl:grid-cols-[1fr_340px]">
        <div className="space-y-6">
          <Card>
            <CardHeader title="Details" />
            <div className="space-y-4 px-5 py-5">
              <Field label="Name" error={problem?.fieldError('name')}>
                {(props) => <Input {...props} maxLength={200} value={name} onChange={(e) => setName(e.target.value)} />}
              </Field>
              <Field label="Description" error={problem?.fieldError('description')}>
                {(props) => <Textarea {...props} rows={5} maxLength={5000} value={description} onChange={(e) => setDescription(e.target.value)} />}
              </Field>
            </div>
          </Card>

          <Card>
            <CardHeader
              title="Variants"
              description={product?.status === 'ACTIVE' ? 'Variants of an active product can be changed but not removed, because carts and stock refer to them.' : 'Each variant is a SKU with its own price and stock.'}
              actions={
                <Button size="sm" onClick={() => setVariants((rows) => [...rows, { key: nextKey(), sku: '', name: '', price: '', saved: false }])}>
                  <PlusIcon /> Add variant
                </Button>
              }
            />
            <div className="space-y-3 px-5 py-5">
              <div className="hidden grid-cols-[1fr_1fr_140px_36px] gap-3 text-[13px] font-medium text-ink sm:grid">
                <span>SKU</span>
                <span>Name</span>
                <span>Price ({currency || 'USD'})</span>
                <span />
              </div>
              {variants.map((variant, index) => (
                <div key={variant.key} className="grid gap-3 sm:grid-cols-[1fr_1fr_140px_36px]">
                  <Input
                    aria-label={`SKU of variant ${index + 1}`}
                    value={variant.sku}
                    placeholder="MUG-STONE-BLACK"
                    className="font-mono uppercase"
                    maxLength={64}
                    aria-invalid={problem?.fieldError(`variants[${index}].sku`) ? true : undefined}
                    onChange={(e) => updateVariant(variant.key, { sku: e.target.value })}
                  />
                  <Input
                    aria-label={`Name of variant ${index + 1}`}
                    value={variant.name}
                    placeholder="Black"
                    maxLength={100}
                    onChange={(e) => updateVariant(variant.key, { name: e.target.value })}
                  />
                  <Input
                    aria-label={`Price of variant ${index + 1}`}
                    inputMode="decimal"
                    value={variant.price}
                    placeholder="18.00"
                    aria-invalid={variant.price !== '' && parseMinor(variant.price) === null ? true : undefined}
                    onChange={(e) => updateVariant(variant.key, { price: e.target.value })}
                  />
                  <Button
                    variant="ghost"
                    aria-label={`Remove variant ${index + 1}`}
                    disabled={variants.length === 1 || (variant.saved && product?.status === 'ACTIVE')}
                    onClick={() => setVariants((rows) => rows.filter((row) => row.key !== variant.key))}
                  >
                    <TrashIcon />
                  </Button>
                  {problem?.fieldError(`variants[${index}].sku`) && (
                    <p className="text-[13px] text-negative sm:col-span-4">SKU: {problem.fieldError(`variants[${index}].sku`)}</p>
                  )}
                </div>
              ))}
              {!pricesValid && <p className="text-[13px] text-negative">Enter each price like 18 or 18.50.</p>}
            </div>
          </Card>

          <Card>
            <CardHeader
              title="Pictures"
              description="An https address or a path on this site. The first picture is the one shown in lists."
              actions={
                <Button size="sm" disabled={images.length >= 20} onClick={() => setImages((rows) => [...rows, { key: nextKey(), url: '', altText: '' }])}>
                  <PlusIcon /> Add picture
                </Button>
              }
            />
            <div className="space-y-3 px-5 py-5">
              {images.length === 0 && <p className="text-sm text-ink-muted">No pictures. The shop shows the product’s initials instead.</p>}
              {images.map((image, index) => (
                <div key={image.key} className="flex gap-3">
                  <ProductImage src={image.url} alt="" name={name || '?'} className="size-[76px] shrink-0 rounded-md border border-line" />
                  <div className="grid flex-1 gap-2">
                    <Input
                      aria-label={`Address of picture ${index + 1}`}
                      placeholder="/products/stoneware-mug.svg"
                      value={image.url}
                      aria-invalid={problem?.fieldError(`images[${index}].url`) ? true : undefined}
                      onChange={(e) => updateImage(image.key, { url: e.target.value })}
                    />
                    <Input
                      aria-label={`Description of picture ${index + 1}`}
                      placeholder="Describe the picture for people who cannot see it"
                      maxLength={300}
                      value={image.altText}
                      onChange={(e) => updateImage(image.key, { altText: e.target.value })}
                    />
                  </div>
                  <Button variant="ghost" aria-label={`Remove picture ${index + 1}`} onClick={() => setImages((rows) => rows.filter((row) => row.key !== image.key))}>
                    <TrashIcon />
                  </Button>
                </div>
              ))}
            </div>
          </Card>
        </div>

        <div className="space-y-6">
          <Card>
            <CardHeader title="Publishing" />
            <div className="space-y-4 px-5 py-5">
              <Field label="Status" hint="Only active products are shown and sold.">
                {(props) => (
                  <Select {...props} value={status} onChange={(e) => setStatus(e.target.value as ProductStatus)}>
                    <option value="DRAFT">Draft</option>
                    <option value="ACTIVE">Active</option>
                    <option value="ARCHIVED">Archived</option>
                  </Select>
                )}
              </Field>
              <Field label="Category" error={problem?.fieldError('categoryId')}>
                {(props) => (
                  <Select {...props} value={categoryId} onChange={(e) => setCategoryId(e.target.value)}>
                    <option value="" disabled>
                      Choose a category
                    </option>
                    {categories.data?.map((category) => (
                      <option key={category.id} value={category.id}>
                        {category.name}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
              <Field label="Currency" hint="Three letters, such as USD." error={problem?.fieldError('currency')}>
                {(props) => <Input {...props} maxLength={3} className="uppercase" value={currency} onChange={(e) => setCurrency(e.target.value)} />}
              </Field>
            </div>
          </Card>
        </div>
      </div>
    </form>
  );
}
