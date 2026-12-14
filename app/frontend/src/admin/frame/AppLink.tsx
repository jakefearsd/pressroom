import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { LinkTarget } from '../routes/railTable';

/** A client-side link to a React route. */
export function AppLink({ target, className, current, id, label, children }: {
  target: LinkTarget; className?: string; current?: boolean; id?: string; label?: string; children: ReactNode;
}) {
  const aria = {
    ...(current === true ? { 'aria-current': 'page' as const } : {}),
    ...(id === undefined ? {} : { id }),
    ...(label === undefined ? {} : { 'aria-label': label })
  };
  return <Link to={target.to} className={className} {...aria}>{children}</Link>;
}
