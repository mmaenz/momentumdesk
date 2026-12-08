-- price (USD) when the symbol was put on the watchlist: the list shows the change since then (green / red)
ALTER TABLE watchlist_items ADD COLUMN added_price NUMERIC(14, 4);
