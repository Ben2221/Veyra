import { useState } from 'react';
import { ImageIcon } from './icons';
import { cx } from './ui';

/**
 * A product picture on a quiet backdrop. Products without a picture, or whose picture fails to
 * load, show their initials rather than a broken image.
 */
export function ProductImage({
  src,
  alt,
  name,
  className,
}: {
  src: string | null | undefined;
  alt: string;
  name: string;
  className?: string;
}) {
  const [failed, setFailed] = useState(false);
  const initials = name
    .split(/\s+/)
    .slice(0, 2)
    .map((word) => word.charAt(0))
    .join('')
    .toUpperCase();
  return (
    <div className={cx('relative overflow-hidden bg-subtle', className)}>
      {src && !failed ? (
        <img
          src={src}
          alt={alt}
          loading="lazy"
          decoding="async"
          onError={() => setFailed(true)}
          className="absolute inset-0 size-full object-cover"
        />
      ) : (
        <div className="absolute inset-0 grid place-items-center text-ink-faint" role="img" aria-label={alt}>
          <div className="flex flex-col items-center gap-1">
            <ImageIcon width={20} height={20} />
            <span className="text-xs font-medium tracking-widest">{initials}</span>
          </div>
        </div>
      )}
    </div>
  );
}
