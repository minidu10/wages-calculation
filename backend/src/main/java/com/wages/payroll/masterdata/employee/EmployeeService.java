package com.wages.payroll.masterdata.employee;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.wages.payroll.api.error.ApiException;
import com.wages.payroll.audit.AuditLogService;
import com.wages.payroll.crypto.BlindIndexer;
import com.wages.payroll.crypto.FieldEncryptor;
import com.wages.payroll.db.DbSessionContext;
import com.wages.payroll.db.DbSessionContext.PlaceScope;
import com.wages.payroll.masterdata.Enums.PayCycle;
import com.wages.payroll.masterdata.place.PlaceRepository;
import com.wages.payroll.security.CurrentUser;

@Service
public class EmployeeService {

    static final String NIC_PATTERN = "^([0-9]{9}[VX]|[0-9]{12})$";
    static final String BANK_ACCOUNT_PATTERN = "^[0-9]{6,20}$";

    /** Write model. For nic / bankAccount: null = keep current value, "" = clear, otherwise replace. */
    public record EmployeeCommand(String epfNo, String fullName, Long homePlaceId, PayCycle payCycle,
                                  String designation, String nic, String bankAccount, String bankCode,
                                  String bankBranchCode, Boolean active) {
    }

    /** Read model. PII is masked; managers outside Head Office get no PII fields at all. */
    public record EmployeeView(String epfNo, String fullName, Long homePlaceId, PayCycle payCycle, String designation,
                               String bankCode, String bankBranchCode, boolean active,
                               String nicMasked, String bankAccountMasked) {
    }

    public record SensitiveView(String epfNo, String nic, String bankAccount, String bankCode, String bankBranchCode) {
    }

    public record PageView<T>(List<T> items, int page, int size, long total) {
    }

    private final EmployeeRepository employees;
    private final PlaceRepository places;
    private final FieldEncryptor encryptor;
    private final BlindIndexer blindIndexer;
    private final AuditLogService audit;

    public EmployeeService(EmployeeRepository employees, PlaceRepository places, FieldEncryptor encryptor,
                           BlindIndexer blindIndexer, AuditLogService audit) {
        this.employees = employees;
        this.places = places;
        this.encryptor = encryptor;
        this.blindIndexer = blindIndexer;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ reads

    @Transactional(readOnly = true)
    public PageView<EmployeeView> search(String query, Long placeId, Boolean active, int page, int size) {
        DbSessionContext scope = CurrentUser.scope();
        Long effectivePlace = placeId;
        if (scope.placeScope() == PlaceScope.PLACE) {
            if (placeId != null && !placeId.equals(scope.placeId())) {
                throw ApiException.forbidden("You can only list employees of your assigned place");
            }
            effectivePlace = scope.placeId();
        } else if (scope.placeScope() != PlaceScope.ALL) {
            throw ApiException.forbidden("No employee data access for this account");
        }

        Specification<Employee> spec = Specification.unrestricted();
        if (effectivePlace != null) {
            Long p = effectivePlace;
            spec = spec.and((root, q, cb) -> cb.equal(root.get("homePlaceId"), p));
        }
        if (active != null) {
            spec = spec.and((root, q, cb) -> cb.equal(root.get("active"), active));
        }
        if (query != null && !query.isBlank()) {
            String like = "%" + query.strip().toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%";
            spec = spec.and((root, q, cb) -> cb.or(
                    cb.like(cb.lower(root.get("fullName")), like, '\\'),
                    cb.like(cb.lower(root.get("epfNo")), like, '\\')));
        }
        Page<Employee> result = employees.findAll(spec,
                PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 200), Sort.by("epfNo")));
        boolean headOffice = scope.placeScope() == PlaceScope.ALL;
        return new PageView<>(result.map(e -> toView(e, headOffice)).getContent(), result.getNumber(),
                result.getSize(), result.getTotalElements());
    }

    @Transactional(readOnly = true)
    public EmployeeView get(String epfNo) {
        Employee e = find(epfNo);
        DbSessionContext scope = CurrentUser.scope();
        if (scope.placeScope() == PlaceScope.PLACE && !e.getHomePlaceId().equals(scope.placeId())) {
            throw ApiException.notFound("Employee", epfNo); // do not reveal existence outside the place
        }
        if (scope.placeScope() == PlaceScope.NONE) {
            throw ApiException.forbidden("No employee data access for this account");
        }
        return toView(e, scope.placeScope() == PlaceScope.ALL);
    }

    /** Full NIC / bank account. HR only (enforced by the controller); every access is audited. */
    @Transactional
    public SensitiveView revealSensitive(String epfNo, String reason) {
        Employee e = find(epfNo);
        audit.append("EMPLOYEE_PII_VIEWED", "employees", epfNo, Map.of("reason", reason));
        return new SensitiveView(epfNo, decrypt(e.getNicEncrypted(), nicAad(epfNo)),
                decrypt(e.getBankAccountEncrypted(), bankAad(epfNo)), e.getBankCode(), e.getBankBranchCode());
    }

    // ------------------------------------------------------------------ writes (MAIN_HR)

    @Transactional
    public EmployeeView create(EmployeeCommand cmd) {
        String epfNo = cmd.epfNo().strip().toUpperCase(Locale.ROOT);
        if (employees.existsById(epfNo)) {
            throw ApiException.conflict("Employee with EPF No " + epfNo + " already exists");
        }
        Employee e = new Employee(epfNo);
        apply(e, cmd);
        return toView(employees.saveAndFlush(e), true);
    }

    @Transactional
    public EmployeeView update(String epfNo, EmployeeCommand cmd) {
        Employee e = find(epfNo);
        if (cmd.epfNo() != null && !e.getEpfNo().equalsIgnoreCase(cmd.epfNo().strip())) {
            throw ApiException.badRequest("EPF No cannot be changed");
        }
        apply(e, cmd);
        return toView(employees.saveAndFlush(e), true);
    }

    private void apply(Employee e, EmployeeCommand cmd) {
        if (!places.existsById(cmd.homePlaceId())) {
            throw ApiException.badRequest("Home place " + cmd.homePlaceId() + " does not exist");
        }
        e.setFullName(cmd.fullName().strip().replaceAll("\\s+", " "));
        e.setHomePlaceId(cmd.homePlaceId());
        e.setPayCycle(cmd.payCycle());
        e.setDesignation(blankToNull(cmd.designation()));
        e.setBankCode(blankToNull(cmd.bankCode()));
        e.setBankBranchCode(blankToNull(cmd.bankBranchCode()));
        if (cmd.active() != null) {
            e.setActive(cmd.active());
        }
        if (cmd.nic() != null) {
            String nic = normaliseNic(cmd.nic());
            if (nic.isEmpty()) {
                e.setNicEncrypted(null);
                e.setNicBlindIndex(null);
            } else {
                if (!nic.matches(NIC_PATTERN)) {
                    throw ApiException.badRequest("NIC must be 9 digits + V/X, or 12 digits");
                }
                e.setNicEncrypted(encryptor.encrypt(nic, nicAad(e.getEpfNo())));
                e.setNicBlindIndex(blindIndexer.index("nic:" + nic));
            }
        }
        if (cmd.bankAccount() != null) {
            String account = cmd.bankAccount().replaceAll("[\\s-]", "");
            if (account.isEmpty()) {
                e.setBankAccountEncrypted(null);
            } else {
                if (!account.matches(BANK_ACCOUNT_PATTERN)) {
                    throw ApiException.badRequest("Bank account must be 6-20 digits");
                }
                e.setBankAccountEncrypted(encryptor.encrypt(account, bankAad(e.getEpfNo())));
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private Employee find(String epfNo) {
        return employees.findById(epfNo.strip().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> ApiException.notFound("Employee", epfNo));
    }

    private EmployeeView toView(Employee e, boolean includeMaskedPii) {
        String nicMasked = null;
        String bankMasked = null;
        if (includeMaskedPii) {
            nicMasked = mask(decrypt(e.getNicEncrypted(), nicAad(e.getEpfNo())));
            bankMasked = mask(decrypt(e.getBankAccountEncrypted(), bankAad(e.getEpfNo())));
        }
        return new EmployeeView(e.getEpfNo(), e.getFullName(), e.getHomePlaceId(), e.getPayCycle(),
                e.getDesignation(), includeMaskedPii ? e.getBankCode() : null,
                includeMaskedPii ? e.getBankBranchCode() : null, e.isActive(), nicMasked, bankMasked);
    }

    private String decrypt(byte[] blob, String aad) {
        return blob == null ? null : encryptor.decrypt(blob, aad);
    }

    static String mask(String value) {
        if (value == null) {
            return null;
        }
        int visible = Math.min(4, value.length());
        return "*".repeat(value.length() - visible) + value.substring(value.length() - visible);
    }

    static String normaliseNic(String nic) {
        return nic.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }

    static String nicAad(String epfNo) {
        return "employees.nic_encrypted:" + epfNo;
    }

    static String bankAad(String epfNo) {
        return "employees.bank_account_encrypted:" + epfNo;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
