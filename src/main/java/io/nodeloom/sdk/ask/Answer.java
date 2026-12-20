package io.nodeloom.sdk.ask;

/** What was decided about a question. */
public final class Answer {

    /** How a question ended. */
    public enum Status {
        APPROVED,
        REFUSED,
        /** Nobody decided in time. */
        EXPIRED,
        /** Your timeout ran out before anybody decided. */
        WAITING
    }

    private final Status status;
    private final String message;
    private final String comment;
    private final String id;

    Answer(Status status, String message, String comment, String id) {
        this.status = status;
        this.message = message;
        this.comment = comment;
        this.id = id;
    }

    /** True only for a clear yes. */
    public boolean isApproved() {
        return status == Status.APPROVED;
    }

    public Status getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    /** What the person wrote, or null. */
    public String getComment() {
        return comment;
    }

    /** The request in NodeLoom, or null when a rule answered at once. */
    public String getId() {
        return id;
    }

    @Override
    public String toString() {
        return status + (message.isEmpty() ? "" : ": " + message);
    }
}
