import { useRef, useState, type ReactNode } from 'react';
import type { components } from '../api/schema';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { DateTime } from '../components/DateTime';
import { useT, type Translate } from '../i18n/messages';

type Mailing = components['schemas']['MailingView'];

/** A message whose one argument is a date: an element, not text, so a placeholder is swapped for <time>. */
function dated(text: (placeholder: string) => string, value: string) {
  const [before = '', after = ''] = text('\u0000').split('\u0000');
  return <>{before}<DateTime value={value} />{after}</>;
}

/** How the automatic email of a post that was not sent stands, in words. */
function standing({ state, at = '' }: Mailing, t: Translate) {
  switch (state) {
    case 'WAITING': return dated((when) => t('newsletter.auto.waiting', when), at);
    case 'RETRYING': return dated((when) => t('newsletter.auto.retrying', when), at);
    case 'FAILED': return t('newsletter.auto.failed');
    case 'LIMITED': return t('newsletter.auto.limited');
    default: return t('newsletter.auto.cancelled');
  }
}

/**
 * An entry's newsletter: "Send as newsletter", a manual, synchronous, cannot-double-send action for a published
 * entry, and, on a weblog that emails its new posts, what happens on its own and the way to stop it. Already sent
 * shows when; no list configured links to the weblog's settings; every send asks first (a mailed typo is permanent).
 */
export function NewsletterCard({ published, countsAsNew, canSend, sentAt, mailing, listConfigured, settingsHref, sending, onSend, onCancelAuto }: {
  published: boolean;
  /** For a post not published yet: whether its date lets it be emailed. */
  countsAsNew: boolean;
  /** Whether this person may publish, and so decide what is emailed; anyone else only reads how it stands. */
  canSend: boolean;
  sentAt: string | undefined;
  /** How the automatic email stands; undefined when the server has nothing to say. */
  mailing: Mailing | undefined;
  listConfigured: boolean;
  settingsHref: string;
  sending: boolean;
  /** Resolves once the call has answered, success or refusal (the confirmation closes then). */
  onSend: () => Promise<void>;
  onCancelAuto: () => Promise<void>;
}) {
  const t = useT();
  const [confirming, setConfirming] = useState(false);
  const sendButton = useRef<HTMLButtonElement>(null);
  // announced when it changes: cancelling takes the pressed button away and changes only these words
  const status = (words: ReactNode) => <p className="pagetip" id="newsletterAuto" role="status">{words}</p>;
  const waits = mailing?.state === 'WAITING' || mailing?.state === 'RETRYING';
  let body;
  if (sentAt !== undefined) {
    body = <p className="pagetip" id="newsletterSentAt">{dated((when) => t('newsletter.sentAt', when), sentAt)}</p>;
  } else if (!published) {
    body = status(mailing !== undefined ? standing(mailing, t)
      : countsAsNew ? t('newsletter.auto.planned') : t('newsletter.auto.oldDate'));
  } else if (!canSend) {
    body = mailing === undefined ? null : status(standing(mailing, t));
  } else if (!listConfigured) {
    body = (
      <p className="pagetip" id="newsletterNoList">
        {t('newsletter.noList')}{' '}<a href={settingsHref}>{t('newsletter.noList.link')}</a>
      </p>
    );
  } else {
    body = (
      <>
        {mailing === undefined ? null : status(standing(mailing, t))}
        <button type="button" ref={sendButton} className={waits ? 'btn btn-outline-secondary btn-sm' : 'btn btn-primary'} id="sendNewsletterButton"
                onClick={() => { setConfirming(true); }}>
          {waits ? t('newsletter.auto.sendNow') : t('newsletter.send')}
        </button>
        {waits ? (
          <button type="button" className="btn btn-link btn-sm" id="cancelNewsletterButton" disabled={sending}
                  onClick={() => { void onCancelAuto().then(() => { sendButton.current?.focus(); }); }}>
            {t('newsletter.auto.cancel')}
          </button>
        ) : null}
      </>
    );
  }
  return body === null ? null : (
    <div id="newsletterCard" className="editor-box editor-rail-extra">
      <p className="rail-group-label">{t('newsletter.cardTitle')}</p>
      {body}
      {confirming ? (
        <ConfirmDialog title={t('newsletter.confirmTitle')} tone="primary"
                       confirmLabel={sending ? t('newsletter.sending') : t('newsletter.send')}
                       onConfirm={() => { if (!sending) { void onSend().then(() => { setConfirming(false); }); } }}
                       onCancel={() => { setConfirming(false); }}>
          <p>{t('newsletter.confirmBody')}</p>
        </ConfirmDialog>
      ) : null}
    </div>
  );
}
