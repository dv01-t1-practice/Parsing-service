-- Snapshots are immutable point-in-time copies of MOEX ISS data: every parsing creates new rows.
-- Snapshots are reused within day windows (00:00 - 24:00 GMT+3), so a rate of a source is snapshotted in every window
-- it is used in, even if the source has not set a new rate since the previous one, e.g. on weekends.
CREATE TABLE currency_snapshots(
    id          UUID        PRIMARY KEY,
    currency    VARCHAR(3)  NOT NULL,             -- ISO 4217 code, e.g. USD
    rate_to_rub NUMERIC     NOT NULL,             -- rubles for one unit of the currency
    source      VARCHAR     NOT NULL,             -- MOEX_INDICATIVE_RATE | MOEX_CETS_TOM
    relevant_at TIMESTAMPTZ NOT NULL,             -- when the source set the rate
    fetched_at  TIMESTAMPTZ NOT NULL              -- the window the snapshot is used in
);

CREATE INDEX currency_snapshots_currency_fetched_at_idx ON currency_snapshots (currency, fetched_at DESC);
-- Snapshots of all currencies taken in a window
CREATE INDEX currency_snapshots_fetched_at_idx ON currency_snapshots (fetched_at);

CREATE TABLE instrument_snapshots(
    id         UUID        PRIMARY KEY,
    type       VARCHAR     NOT NULL,
    isin       VARCHAR     NOT NULL,
    sec_id     VARCHAR     NOT NULL,              -- MOEX security code, e.g. SU26238RMFS4
    board_id   VARCHAR     NOT NULL,              -- MOEX board the data was taken from, e.g. TQOB
    short_name VARCHAR     NOT NULL,
    name       VARCHAR     NOT NULL,
    source     VARCHAR     NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX instrument_snapshots_isin_fetched_at_idx ON instrument_snapshots (isin, fetched_at DESC);
CREATE INDEX instrument_snapshots_sec_id_fetched_at_idx ON instrument_snapshots (sec_id, fetched_at DESC);

CREATE TABLE bond_snapshots(
    instrument_snapshot_id          UUID       PRIMARY KEY REFERENCES instrument_snapshots(id) ON DELETE CASCADE,
    trade_date                      DATE,
    settle_date                     DATE       NOT NULL, -- cash flows after this date belong to a buyer
    maturity_date                   DATE,                -- NULL for perpetual bonds
    offer_date                      DATE,
    face_currency                   VARCHAR(3) NOT NULL, -- currency of face value, price and coupons (MOEX FACEUNIT)
    settlement_currency             VARCHAR(3) NOT NULL, -- currency of accrued interest (MOEX CURRENCYID)
    face_currency_snapshot_id       UUID       REFERENCES currency_snapshots(id), -- NULL for RUB
    settlement_currency_snapshot_id UUID       REFERENCES currency_snapshots(id), -- NULL for RUB
    face_value                      NUMERIC    NOT NULL, -- outstanding face value of one bond on settle date
    initial_face_value              NUMERIC,
    lot_size                        INTEGER    NOT NULL,
    clean_price                     NUMERIC    NOT NULL, -- percent of face value
    price_source                    VARCHAR    NOT NULL, -- MOEX field the clean price was taken from
    accrued_interest                NUMERIC    NOT NULL, -- one bond, in settlement currency
    effective_yield                 NUMERIC,             -- percent, annual compounding (MOEX methodology)
    duration_days                   INTEGER,             -- Macaulay duration in days
    yield_date                      DATE,                -- date yield and duration are calculated to
    yield_date_type                 VARCHAR,             -- MATDATE, OFFERDATE, ...
    coupon_type                     VARCHAR    NOT NULL,
    coupon_frequency                INTEGER,             -- coupon payments per year
    coupon_period_days              INTEGER,
    coupon_value                    NUMERIC,             -- current coupon, in face currency
    coupon_percent                  NUMERIC,
    next_coupon_date                DATE
);

CREATE TABLE bond_cash_flows(
    id               UUID    PRIMARY KEY,
    bond_snapshot_id UUID    NOT NULL REFERENCES bond_snapshots(instrument_snapshot_id) ON DELETE CASCADE,
    type             VARCHAR NOT NULL,                   -- COUPON | AMORTIZATION | OFFER
    payment_date     DATE    NOT NULL,
    start_date       DATE,                               -- start of the coupon period
    face_value       NUMERIC,
    amount           NUMERIC,                            -- one bond, in face currency; NULL when not known yet
    rate_percent     NUMERIC                             -- coupon rate or percent of face value
);

CREATE INDEX bond_cash_flows_bond_snapshot_id_idx ON bond_cash_flows (bond_snapshot_id);
