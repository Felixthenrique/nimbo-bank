import { useCallback, useEffect, useRef, useState } from "react";
import { getStatementPage, type ApiError, type StatementPage } from "./api";
import { periodError, startOfLocalDay, type Filters } from "./history";
import { asApiError } from "./useStatement";

const PAGE_SIZE = 50;
interface State {
  key: string;
  page: StatementPage | null;
  busy: boolean;
  error: ApiError | null;
}

/** Fetch small windows; discard obsolete searches and cancel requests when filters or accounts change. */
export function useStatementHistory(
  accountId: string,
  { start, end, query }: Filters,
  refreshVersion: number,
) {
  const key = JSON.stringify([accountId, start, end, query, refreshVersion]);
  const invalid = periodError({ start, end }) !== null;
  const [state, setState] = useState<State>({
    key,
    page: null,
    busy: true,
    error: null,
  });
  const latest = useRef(0);
  const request = useRef<AbortController | null>(null);
  const pending = useRef(false);
  const options = useCallback(
    () => ({
      limit: PAGE_SIZE,
      from: start ? startOfLocalDay(start)?.toISOString() : undefined,
      until: end ? startOfLocalDay(end, 1)?.toISOString() : undefined,
      q: query.trim(),
    }),
    [start, end, query],
  );

  useEffect(() => {
    const generation = ++latest.current;
    pending.current = false;
    setState({ key, page: null, busy: !invalid, error: null });
    if (invalid) return;
    const controller = new AbortController();
    request.current = controller;
    const timer = window.setTimeout(
      () => {
        pending.current = true;
        void getStatementPage(accountId, {
          ...options(),
          signal: controller.signal,
        })
          .then((page) => {
            if (generation === latest.current)
              setState({ key, page, busy: false, error: null });
          })
          .catch((error) => {
            if (generation === latest.current && !controller.signal.aborted) {
              setState({
                key,
                page: null,
                busy: false,
                error: asApiError(error),
              });
            }
          })
          .finally(() => {
            if (generation === latest.current) pending.current = false;
          });
      },
      query.trim() ? 200 : 0,
    );
    return () => {
      window.clearTimeout(timer);
      request.current?.abort();
      latest.current++;
      pending.current = false;
    };
  }, [accountId, key, invalid, options, query]);

  const current: State =
    state.key === key
      ? state
      : { key, page: null, busy: !invalid, error: null };
  const loadMore = useCallback(async () => {
    if (!current.page?.nextCursor || current.busy || pending.current || invalid)
      return;
    const generation = latest.current;
    const cursor = current.page.nextCursor;
    const controller = new AbortController();
    request.current = controller;
    pending.current = true;
    setState((s) => ({ ...s, busy: true, error: null }));
    try {
      const older = await getStatementPage(accountId, {
        ...options(),
        before: cursor,
        signal: controller.signal,
      });
      if (generation !== latest.current) return;
      setState((s) => {
        if (s.key !== key || !s.page) return s;
        const known = new Set(s.page.transactions.map((t) => t.transactionId));
        return {
          key,
          page: {
            ...older,
            transactions: [
              ...older.transactions.filter((t) => !known.has(t.transactionId)),
              ...s.page.transactions,
            ],
          },
          busy: false,
          error: null,
        };
      });
    } catch (error) {
      if (generation === latest.current && !controller.signal.aborted) {
        setState((s) => ({ ...s, busy: false, error: asApiError(error) }));
      }
    } finally {
      if (generation === latest.current) pending.current = false;
    }
  }, [accountId, current.page, current.busy, key, invalid, options]);

  return { ...current, loadMore };
}
