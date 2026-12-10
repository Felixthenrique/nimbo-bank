package com.nimbo.account;

import java.util.UUID;


public class Account {
    private final UUID accountId = UUID.randomUUID();
    private int balanceCents;

    public Account(int initialCents) {
        this.balanceCents = initialCents;
    }

    public boolean withdraw(int amountCents) {
        if (amountCents <= 0) {
            return false;
        }
        if (amountCents > balanceCents) {
            return false;
        }

        balanceCents = balanceCents - amountCents;
        return true;
    }


    public boolean deposit(int amountCents) {
        if (amountCents <= 0) {
            return false;
        }

        balanceCents = balanceCents + amountCents;
        return true;
    }

    public int getBalanceCents() {
        return balanceCents;
    }

    public boolean transferTo(Account destination, int amountCents) {
        if (destination == null) {
            return false;
        }
        if (destination == this) {
            return false;
        }

        boolean withdrawn = this.withdraw(amountCents);

        if (!withdrawn) {
            return false;
        }

        destination.deposit(amountCents);
        return true;
    }

    public UUID getAccountId() {
        return accountId;
    }

    public static void main(String[] args) {
        Account alice = new Account(10_000);
        Account bob = new Account(5_000);
        System.out.println(alice.transferTo(bob, 2_000));
        System.out.println(alice.getBalanceCents());
        System.out.println(bob.getBalanceCents());
    }
}
