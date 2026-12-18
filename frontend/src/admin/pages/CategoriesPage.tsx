import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../lib/api/client';
import { admin } from '../../lib/api/endpoints';
import type { Category } from '../../lib/api/types';
import { useDocumentTitle } from '../../lib/use-document-title';
import { LayersIcon } from '../../components/icons';
import { useToast } from '../../components/toast';
import {
  Button,
  Card,
  CardHeader,
  EmptyState,
  ErrorState,
  Field,
  FormError,
  Input,
  LoadingBlock,
  Mono,
  PageHeader,
  Table,
  Td,
  Th,
} from '../../components/ui';
import { useCategories } from '../../store/catalog';

export function slugify(name: string): string {
  return name
    .toLowerCase()
    .normalize('NFKD')
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '')
    .slice(0, 100);
}

export function CategoriesPage() {
  useDocumentTitle('Categories');
  const categories = useCategories();
  const [editing, setEditing] = useState<Category | null>(null);

  return (
    <>
      <PageHeader title="Categories" description="How the shop groups products. The slug appears in addresses, so change it with care." />
      <div className="grid gap-6 xl:grid-cols-[1fr_360px]">
        <Card>
          {categories.isPending ? (
            <LoadingBlock />
          ) : categories.isError ? (
            <ErrorState error={categories.error} onRetry={() => categories.refetch()} />
          ) : categories.data.length === 0 ? (
            <EmptyState icon={<LayersIcon />} title="No categories yet" description="Create the first one to start adding products." />
          ) : (
            <Table label="Categories">
              <thead>
                <tr>
                  <Th>Name</Th>
                  <Th>Slug</Th>
                  <Th>Products</Th>
                  <Th align="right"><span className="sr-only">Actions</span></Th>
                </tr>
              </thead>
              <tbody>
                {categories.data.map((category) => (
                  <tr key={category.id} className={editing?.id === category.id ? 'bg-accent-soft/50' : 'hover:bg-subtle/50'}>
                    <Td className="font-medium text-ink">{category.name}</Td>
                    <Td><Mono className="text-ink-muted">{category.slug}</Mono></Td>
                    <Td>
                      <Link to={`/admin/products?category=${category.slug}`} className="text-sm text-accent hover:underline">
                        View products
                      </Link>
                    </Td>
                    <Td align="right">
                      <Button size="sm" variant="ghost" onClick={() => setEditing(category)}>
                        Edit
                      </Button>
                    </Td>
                  </tr>
                ))}
              </tbody>
            </Table>
          )}
        </Card>
        <CategoryForm key={editing?.id ?? 'new'} category={editing} onDone={() => setEditing(null)} />
      </div>
    </>
  );
}

function CategoryForm({ category, onDone }: { category: Category | null; onDone: () => void }) {
  const queryClient = useQueryClient();
  const toast = useToast();
  const [name, setName] = useState(category?.name ?? '');
  const [slug, setSlug] = useState(category?.slug ?? '');
  const [slugTouched, setSlugTouched] = useState(Boolean(category));
  const effectiveSlug = slugTouched ? slug : slugify(name);

  const refresh = () => queryClient.invalidateQueries({ queryKey: ['categories'] });
  const save = useMutation({
    mutationFn: () => {
      const body = { name: name.trim(), slug: effectiveSlug };
      return category ? admin.updateCategory(category.id, body) : admin.createCategory(body);
    },
    onSuccess: () => {
      void refresh();
      toast.success(category ? 'Category saved.' : 'Category created.');
      setName('');
      setSlug('');
      setSlugTouched(false);
      onDone();
    },
  });
  const remove = useMutation({
    mutationFn: () => admin.deleteCategory(category!.id),
    onSuccess: () => {
      void refresh();
      toast.success('Category deleted.');
      onDone();
    },
  });
  const problem = save.error instanceof ApiError ? save.error : null;

  const submit = (event: FormEvent) => {
    event.preventDefault();
    save.mutate();
  };

  return (
    <Card className="h-fit">
      <CardHeader title={category ? `Edit ${category.name}` : 'New category'} />
      <form onSubmit={submit} className="space-y-4 px-5 py-5" noValidate>
        {problem && problem.fieldErrors.length === 0 && <FormError error={problem} />}
        {remove.isError && <FormError error={remove.error} />}
        <Field label="Name" error={problem?.fieldError('name')}>
          {(props) => <Input {...props} maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />}
        </Field>
        <Field label="Slug" hint="Lower-case words joined by hyphens." error={problem?.fieldError('slug')}>
          {(props) => (
            <Input
              {...props}
              className="font-mono"
              maxLength={100}
              value={effectiveSlug}
              onChange={(e) => {
                setSlugTouched(true);
                setSlug(e.target.value);
              }}
            />
          )}
        </Field>
        <div className="flex items-center justify-between gap-2 pt-1">
          {category ? (
            <div className="flex gap-2">
              <Button variant="danger" size="sm" onClick={() => remove.mutate()} loading={remove.isPending}>
                Delete
              </Button>
              <Button variant="ghost" size="sm" onClick={onDone}>
                Cancel
              </Button>
            </div>
          ) : (
            <span />
          )}
          <Button type="submit" variant="primary" loading={save.isPending} disabled={!name.trim() || !effectiveSlug}>
            {category ? 'Save' : 'Create'}
          </Button>
        </div>
      </form>
    </Card>
  );
}
