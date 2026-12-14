import { useParams } from 'react-router';
import { useWeblog } from '../../../src/admin/api/queries';
import { useBoot } from '../../../src/admin/context';
import { PageTitle } from '../../../src/admin/frame/PageTitle';
import { useT } from '../../../src/admin/i18n/messages';

/**
 * Stand-ins for the two overview pages in the frame's tests: only the heading, as the placeholders they replaced were, so the
 * pages' own links stay out of queries about the rail.
 */
export function WeblogPageStub() {
  const handle = useParams()['handle'];
  const { site } = useBoot();
  const weblog = useWeblog(handle === site.siteSpaceHandle ? undefined : handle);
  return <PageTitle>{weblog.data?.name ?? handle ?? ''}</PageTitle>;
}

export function AdminPageStub() {
  const t = useT();
  return <PageTitle>{t('tabbedmenu.admin')}</PageTitle>;
}
