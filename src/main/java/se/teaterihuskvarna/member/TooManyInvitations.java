package se.teaterihuskvarna.member;

import java.io.Serial;

/// A member has sent as many household invitations as one account may in 24
/// hours, [InvitationService#HOUSEHOLD_LIMIT]. The API answers 429.
public class TooManyInvitations extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    TooManyInvitations() {
        super("the account has sent as many invitations as it may in 24 hours");
    }
}
