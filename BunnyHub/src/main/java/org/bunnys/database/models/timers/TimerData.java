package org.bunnys.database.models.timers;

import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;
import org.bunnys.handler.database.VersionedDocument;

/** A user's timer document: the active session, current semester and account. Writes are revision-checked. */
public class TimerData implements VersionedDocument {
    private Long revision;
    public Long getRevision() { return revision; }
    public void setRevision(Long revision) { this.revision = revision; }
    @BsonId
    private ObjectId id;

    private String streakTimezone = "UTC";
    public String getStreakTimezone() { return streakTimezone == null ? "UTC" : streakTimezone; }
    public void setStreakTimezone(String zone) { streakTimezone = zone; }

    private Account account;
    private Semester currentSemester = new Semester();
    private Session sessionData = new Session();

    public TimerData() {
    }

    public ObjectId getId() {
        return id;
    }

    public void setId(ObjectId id) {
        this.id = id;
    }

    public Account getAccount() {
        return account;
    }

    public void setAccount(Account account) {
        this.account = account;
    }

    public Semester getCurrentSemester() {
        return currentSemester;
    }

    public void setCurrentSemester(Semester currentSemester) {
        this.currentSemester = currentSemester == null ? new Semester() : currentSemester;
    }

    public Session getSessionData() {
        return sessionData;
    }

    public void setSessionData(Session sessionData) {
        this.sessionData = sessionData == null ? new Session() : sessionData;
    }
}
