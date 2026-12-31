# Auction settlement

Bids are held when placed. At the deadline the highest bidder receives the item
by mail. The seller receives the winning bid, and other bidders get their money
back. With no bids, the item goes back to the seller. The five-minute expiration
task handles delivery. At the deadline, bids and cancellations close and the
listing stops counting toward the seller's limit. It leaves search, category
pages, personal listings, My Bids and active cloud snapshots immediately.
The item and held bids stay in the database until settlement succeeds.

Before charging the listing fee or removing a stack, the plugin reads the saved
item back and checks that it matches the original, including quantity and metadata.
If a listed item can no longer be loaded or its stack size disagrees with the
listed quantity, the auction refuses new bids, raises and buyouts.
Existing bidders can still find the auction number and their bid under My Bids.
Right-click the barrier there to cancel before the deadline. After the deadline,
settlement waits until the full stack can be restored. The plugin never fills
in missing items or overwrites the saved quantity.

A sale writes the mail and outstanding payments to SQLite in one transaction.
Both buyouts and scheduled sales use the same payment process. A rejected
payment stays in `auction_credits` for the next expiration run.

If a plugin callback tries to place a bid, buy an item, cancel a bid or send
a player payment during another auction database transaction, the new action
is declined. Retry after the original action finishes. This keeps the first
action's balance change and its bid together.

## Changing economy providers

The first successful bid records the economy (`internal` or `vault:<name>`) in
`auction_items.bid_provider`. While bids are held, raises, new bids, buyouts
and cancellations require that same provider. Refunding the last bid releases
the listing to accept bids in the current economy.

If the server restarts with a different provider, the winner still gets the
item at expiry. The seller's payment and all refunds wait in `auction_credits`
until the original economy returns. The expiration task retries them every
five minutes. Keep Vault provider names distinct and stable.

On upgrade, keep the original economy active until all earlier bids have
settled or been refunded. Older listings have no record of the provider that
took the money. They continue to use the active provider until another bid
records it. A credit from an older test build with no provider recorded needs
manual review. Confirm the original provider before setting its identifier.

## Interrupted Vault payments

For a player cancelling a bid, the plugin records the bidder in
`auction_items.refund_bidder` before calling Vault. Other bids, buyouts,
cancellations and settlement wait while the refund is in progress. A confirmed
rejection keeps the original bid. A successful refund removes it.

If Vault disconnects before confirming the refund, the bid is cancelled and
the refund goes to manual review. If the server stops mid-call, startup
finishes this step before accepting bids. The same review is needed if the
database failed to record a completed call. Restart the plugin after fixing
the database error so it can recover any interrupted refunds.

If the server stops during a Vault call or the provider throws, an outstanding
credit can have `processing = 1`. Automatic retries skip it because the provider
may already have credited the account. With the server stopped, back up
`auction.db` and compare the credit ID, auction ID, recipient UUID and amount
against the economy provider's transaction log. For a confirmed payment, remove
only that credit row. For a confirmed failure, set that row's `processing` to 0
so it can be retried. Leave uncertain payments on hold until verified.

Existing inactive auctions are left unchanged. Their items may already have
been collected, so past losses need individual review.
