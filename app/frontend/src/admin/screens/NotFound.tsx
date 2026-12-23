import { Link } from 'react-router';
import { EmptyState } from '../components/EmptyState';
import { PageTitle } from '../frame/PageTitle';
import { useT } from '../i18n/messages';

/** An address that leads nowhere, or to something this person may not see (the API says 404 for both), with the way back. */
export function NotFound() {
  const t = useT();
  return (
    <>
      <PageTitle>{t('app.notFound.title')}</PageTitle>
      <EmptyState title={t('app.notFound')}>
        <Link to="/" className="btn btn-secondary">{t('mainPage.mainMenu')}</Link>
      </EmptyState>
    </>
  );
}
