package se.teaterihuskvarna.administrator;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import se.teaterihuskvarna.login.AdministratorId;
import se.teaterihuskvarna.login.ActingDevice;

/// Write the history of administrator removals: one row per removal and per
/// restore. Names and device are copied into the row, not looked up when the log
/// is read, becuase `administrator.rectivate()` can change a name and a log must
/// not change afterwards.
@Service
public class AdminRemovalLogService{

    private final AdminRemovalLogRepository repository;
    private final AdministratorRepository administrators;
    private final Clock clock;

    AdminRemovalLogService(AdminRemovalLogRepository repository, AdministratorRepository administrators, Clock clock) {
        this.repository = repository;
        this.administrators = administrators;
        this.clock = clock;
    }
    /// @param removed the administrator who was removed
    /// @param actorId the id of the administrator who removed them
    @Transactional
    public void recordRemoval(Administrator removed, AdministratorId actorId) {
        record(removed, actorId, "Removed");
    }
    /// @param restored the administrator who became active again
    /// @param actorId the id of the administrator who added them
    @Transactional
    public void recordRestore(Administrator restored, AdministratorId actorId) {
        record(restored, actorId, "Restored");
    }
    private void record(Administrator subject, AdministratorId actorId, String event) {
        Administrator actor = administrators.findActiveById(actorId.value())
            .orElseThrow(NoSuchAdministrator::new);
        repository.save(new AdminRemovalLog(
                subject.id().value(), subject.getFullName(), actorId.value(), actor.getFullName(), event,
                clock.instant(), ActingDevice.name()));
    }
    /// @return the whole log, newest first
    @Transactional(readOnly = true)
    public List<AdminRemovalLogEntry> entries() {
        return repository.findAllByOrderByOccurredAtDesc().stream()
                .map(row -> new AdminRemovalLogEntry(
                    row.getId(),
                    row.getAdministratorName(),
                    row.getActorName(),
                    row.getEvent(),
                    row.getOccurredAt(),
                    row.getDevice()))
    .toList();
    }
}
