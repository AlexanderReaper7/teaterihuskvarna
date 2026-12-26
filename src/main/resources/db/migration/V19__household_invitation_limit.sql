-- One row per invitation a member sent to somebody in their household, so that
-- one account can send a limited number in 24 hours: HouseholdInvitationLimit.
-- The invitation table cannot be counted, since it holds one row per invited
-- member and sending again replaces it. Who was invited is not stored here.
-- Rows older than 24 hours are deleted.
CREATE TABLE household_invitation_sent (
    id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    account_id  BIGINT       NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    sent_at     TIMESTAMPTZ  NOT NULL
);

CREATE INDEX household_invitation_sent_account ON household_invitation_sent (account_id, sent_at);
