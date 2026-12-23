import { useParams } from 'react-router';
import { ApiError } from '../../api/problem';

/** The `:handle` of a weblog-scoped route. */
export function useHandle(): string {
  return useParams()['handle'] ?? '';
}

/** One line for a failure in a batch: "<what>: <why>". */
export function failureLine(label: string, error: unknown): string {
  return `${label}: ${error instanceof Error ? (error instanceof ApiError ? (error.messages[0] ?? error.message) : error.message) : String(error)}`;
}

/** The weblog's public address with a trailing slash: the server's own (`absoluteUrl`: custom domain, virtual host or site url). */
export function weblogAddress(absoluteUrl: string | undefined): string | undefined {
  if (absoluteUrl === undefined || absoluteUrl === '') {
    return undefined;
  }
  return absoluteUrl.endsWith('/') ? absoluteUrl : `${absoluteUrl}/`;
}
