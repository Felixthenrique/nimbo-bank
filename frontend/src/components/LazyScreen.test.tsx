// @vitest-environment jsdom
import { lazy } from 'react';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { LazyScreen } from './LazyScreen';

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe('LazyScreen', () => {
  it('keeps navigation available during a slow download', () => {
    const Pending = lazy(() => new Promise<{ default: () => React.JSX.Element }>(() => {}));
    const onBack = vi.fn();
    render(<LazyScreen title="Cartão de crédito" onBack={onBack}><Pending /></LazyScreen>);
    expect(screen.getByRole('heading', { name: 'Cartão de crédito' })).toBeTruthy();
    expect(screen.getByRole('status').textContent).toBe('Carregando…');
    fireEvent.click(screen.getByRole('button', { name: 'Voltar' }));
    expect(onBack).toHaveBeenCalledOnce();
  });

  it('offers a safe recovery when a lazy import fails', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const Broken = lazy(() => Promise.reject(new Error('Chunk unavailable')));
    const onBack = vi.fn();
    render(<LazyScreen title="Nimbo Score" onBack={onBack}><Broken /></LazyScreen>);
    expect((await screen.findByRole('alert')).textContent).toContain('Não foi possível abrir');
    expect(screen.getByRole('button', { name: 'Recarregar página' })).toBeTruthy();
    fireEvent.click(screen.getByRole('button', { name: 'Voltar' }));
    expect(onBack).toHaveBeenCalledOnce();
  });
});
