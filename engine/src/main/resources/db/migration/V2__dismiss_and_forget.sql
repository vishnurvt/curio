-- Two more things visitors can do. Both wipe what they did with that listing before.
ALTER TABLE visitor_event DROP CONSTRAINT visitor_event_action_check;
ALTER TABLE visitor_event ADD CONSTRAINT visitor_event_action_check CHECK (action IN (1, 2, 3, 12, 13, 14, 15));

COMMENT ON COLUMN visitor_event.action IS
    '1 view, 2 like, 3 add to cart, 12 unlike, 13 remove from cart, 14 dismiss, 15 forget';
