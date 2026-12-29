-- Listings shown in the shop.
CREATE TABLE listing (
    id            bigint PRIMARY KEY,
    name          text          NOT NULL CHECK (name <> ''),
    price         numeric(10, 2) NOT NULL CHECK (price >= 0),
    department    text          NOT NULL,
    category      text          NOT NULL,
    category_slug text          NOT NULL,
    subcategory   text,
    brand         text,
    condition     text,
    popularity    real          NOT NULL DEFAULT 0,
    in_catalogue  boolean       NOT NULL DEFAULT true,
    sold_at       timestamptz
);

-- One index for each way of browsing, holding only what can be shown.
CREATE INDEX listing_popular ON listing (popularity DESC, id) WHERE in_catalogue AND sold_at IS NULL;
CREATE INDEX listing_price ON listing (price, id) WHERE in_catalogue AND sold_at IS NULL;
CREATE INDEX listing_category_popular ON listing (category_slug, popularity DESC, id)
    WHERE in_catalogue AND sold_at IS NULL;
CREATE INDEX listing_category_price ON listing (category_slug, price, id)
    WHERE in_catalogue AND sold_at IS NULL;

CREATE TABLE catalogue_import (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    fingerprint text        NOT NULL,
    listings    integer     NOT NULL,
    imported_at timestamptz NOT NULL DEFAULT now()
);

-- Everything visitors do, in the order it was saved. Nothing here identifies a person.
CREATE TABLE visitor_event (
    seq         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    uuid        NOT NULL UNIQUE,
    visitor_id  uuid        NOT NULL,
    listing_id  bigint      NOT NULL REFERENCES listing (id),
    action      smallint    NOT NULL CHECK (action IN (1, 2, 3, 12, 13)),
    happened_at timestamptz NOT NULL
);

CREATE INDEX visitor_event_by_visitor ON visitor_event (visitor_id, seq DESC);

COMMENT ON COLUMN visitor_event.action IS '1 view, 2 like, 3 add to cart, 12 unlike, 13 remove from cart';
