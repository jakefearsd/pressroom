import { useT } from '../../i18n/messages';
import { SiteLook } from '../SiteLook';
import type { SettingsFormApi } from './form';

/** The look of the site (palette, type, header, density, images, logo, favicon). */
export function LookSection({ form, handle, theme, fieldProps }: {
  form: SettingsFormApi; handle: string; theme: string | undefined;
  fieldProps: (key: string, base: string) => Record<string, unknown>;
}) {
  const t = useT();
  return (
    <>
      <h2 className="section-head" id="settings-sitelook">{t('weblogSettings.site.title')}</h2>
      <SiteLook values={form.values} onChange={(key, value) => { form.set(key, value); }} handle={handle} theme={theme}
                fieldProps={fieldProps} feedback={form.field} />
    </>
  );
}
