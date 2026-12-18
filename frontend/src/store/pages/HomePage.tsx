import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { catalog } from '../../lib/api/endpoints';
import { useDocumentTitle } from '../../lib/use-document-title';
import { ArrowRightIcon, MailIcon, ReturnIcon, TruckIcon } from '../../components/icons';
import { ProductImage } from '../../components/product-image';
import { ButtonLink, ErrorState } from '../../components/ui';
import { ProductCard, ProductGridSkeleton, useCategories } from '../catalog';

export function HomePage() {
  useDocumentTitle(undefined);
  const categories = useCategories();
  const newest = useQuery({
    queryKey: ['products', { size: 8 }],
    queryFn: () => catalog.products({ size: 8 }),
  });
  // One picture per category, taken from the products already loaded for the page.
  const all = useQuery({ queryKey: ['products', { size: 100 }], queryFn: () => catalog.products({ size: 100 }) });
  const coverFor = (slug: string) => all.data?.items.find((product) => product.categorySlug === slug && product.imageUrl);
  const hero = newest.data?.items.find((product) => product.imageUrl);

  return (
    <div>
      <section className="mx-auto grid max-w-7xl items-center gap-10 px-4 pt-12 pb-16 sm:px-6 md:grid-cols-[1.1fr_1fr] md:pt-20 md:pb-24">
        <div className="animate-enter">
          <p className="text-[13px] font-medium tracking-wide text-accent uppercase">New season, same care</p>
          <h1 className="mt-4 max-w-xl text-4xl leading-[1.08] font-semibold tracking-tight text-balance text-ink sm:text-5xl">
            Everyday goods, made to be used for years.
          </h1>
          <p className="mt-5 max-w-md text-base text-ink-muted">
            Kitchenware, desk essentials, travel gear and bedding, chosen for how they wear in rather than how they
            look on day one.
          </p>
          <div className="mt-8 flex flex-wrap gap-3">
            <ButtonLink to="/products" variant="primary" size="lg">
              Shop all products <ArrowRightIcon />
            </ButtonLink>
            {categories.data?.[0] && (
              <ButtonLink to={`/products?category=${categories.data[0].slug}`} size="lg">
                Browse {categories.data[0].name.toLowerCase()}
              </ButtonLink>
            )}
          </div>
        </div>
        <div className="relative">
          {hero ? (
            <Link to={`/products/${hero.id}`} className="group relative ml-auto block max-w-[540px]" aria-label={hero.name}>
              <ProductImage
                src={hero.imageUrl}
                alt={hero.name}
                name={hero.name}
                className="ml-auto aspect-square w-full max-w-[540px] rounded-2xl border border-line"
              />
              <div className="absolute bottom-4 left-4 rounded-lg border border-line bg-surface/90 px-3 py-2 text-sm backdrop-blur">
                <span className="font-medium text-ink">{hero.name}</span>
              </div>
            </Link>
          ) : (
            <div className="ml-auto aspect-square w-full max-w-[540px] rounded-2xl border border-line bg-subtle" />
          )}
        </div>
      </section>

      <section aria-labelledby="categories" className="mx-auto max-w-7xl px-4 sm:px-6">
        <h2 id="categories" className="text-lg font-semibold tracking-tight text-ink">
          Shop by category
        </h2>
        <div className="mt-5 grid grid-cols-2 gap-4 lg:grid-cols-4">
          {categories.isPending &&
            Array.from({ length: 4 }, (_, index) => <div key={index} className="aspect-[4/3] animate-pulse rounded-xl bg-subtle" />)}
          {categories.data?.map((category) => {
            const cover = coverFor(category.slug);
            return (
              <Link
                key={category.id}
                to={`/products?category=${category.slug}`}
                className="group relative block overflow-hidden rounded-xl border border-line"
              >
                <ProductImage src={cover?.imageUrl} alt="" name={category.name} className="aspect-[4/3]" />
                <div className="absolute inset-x-0 bottom-0 flex items-center justify-between bg-gradient-to-t from-black/45 to-transparent px-4 pt-10 pb-3">
                  <span className="text-[15px] font-medium text-white">{category.name}</span>
                  <ArrowRightIcon className="text-white/80 transition-transform group-hover:translate-x-0.5" />
                </div>
              </Link>
            );
          })}
        </div>
      </section>

      <section aria-labelledby="newest" className="mx-auto max-w-7xl px-4 pt-16 pb-6 sm:px-6">
        <div className="flex items-end justify-between">
          <h2 id="newest" className="text-lg font-semibold tracking-tight text-ink">
            New arrivals
          </h2>
          <Link to="/products" className="text-sm text-ink-muted hover:text-ink">
            View all
          </Link>
        </div>
        <div className="mt-5">
          {newest.isPending ? (
            <ProductGridSkeleton count={4} />
          ) : newest.isError ? (
            <ErrorState error={newest.error} onRetry={() => newest.refetch()} />
          ) : (
            <div className="grid grid-cols-2 gap-x-5 gap-y-10 md:grid-cols-3 lg:grid-cols-4">
              {newest.data.items.slice(0, 8).map((product) => (
                <ProductCard
                  key={product.id}
                  product={product}
                  categoryName={categories.data?.find((category) => category.slug === product.categorySlug)?.name}
                />
              ))}
            </div>
          )}
        </div>
      </section>

      <section className="mx-auto max-w-7xl px-4 py-16 sm:px-6">
        <div className="grid gap-px overflow-hidden rounded-xl border border-line bg-line md:grid-cols-3">
          {[
            {
              icon: <TruckIcon />,
              title: 'Follow every order',
              text: 'See each step from payment to the warehouse to your door, with the carrier and tracking number.',
            },
            {
              icon: <ReturnIcon />,
              title: 'Change your mind',
              text: 'Cancel any order that has not shipped yet. If you already paid, the money goes back automatically.',
            },
            {
              icon: <MailIcon />,
              title: 'Kept in the loop',
              text: 'An email when we receive your payment, when your order ships and when it arrives.',
            },
          ].map((item) => (
            <div key={item.title} className="bg-surface p-6">
              <div className="grid size-9 place-items-center rounded-lg bg-accent-soft text-accent">{item.icon}</div>
              <h3 className="mt-4 text-[15px] font-medium text-ink">{item.title}</h3>
              <p className="mt-1.5 text-sm text-ink-muted">{item.text}</p>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
