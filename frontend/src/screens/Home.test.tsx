// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Home } from './Home';

afterEach(cleanup);

const ID = '11111111-1111-4111-8111-111111111111';

describe('Home', () => {
  it('oferece crédito de teste, Pix, chaves e extrato, sem saque', () => {
    const onNavigate = vi.fn();
    render(
      <Home
        accountId={ID}
        statement={{ accountId: ID, holderName: 'Lia Cirro', balanceCents: 0, transactions: [] }}
        error={null}
        loading={false}
        updatedAt={null}
        onRefresh={vi.fn()}
        onNavigate={onNavigate}
        onLeave={vi.fn()}
      />,
    );

    const actions = screen.getByRole('navigation', { name: 'Operações' });
    expect(actions.textContent).not.toMatch(/Sacar|Saque/);
    expect(screen.getByText('Lia Cirro · conta de teste')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Crédito de teste' }));
    fireEvent.click(screen.getByRole('button', { name: 'Pix' }));
    fireEvent.click(screen.getByRole('button', { name: 'Minhas chaves' }));
    expect(onNavigate.mock.calls.map(([view]) => view)).toEqual(['deposit', 'transfer', 'keys']);
  });
});
