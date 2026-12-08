package au.gov.nsw.revenue.fines;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class FinesController {
    private final FinesService service;

    FinesController(FinesService service) {
        this.service = service;
    }

    @GetMapping("/fines/{id}")
    FinesService.Fine fine(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.fine(id, jwt.getSubject());
    }

    @PostMapping("/fines/{id}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    FinesService.Created review(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                @Valid @RequestBody ReviewRequest request) {
        return service.submitReview(id, jwt.getSubject(), request.reason());
    }

    @PostMapping("/fines/{id}/payments")
    @ResponseStatus(HttpStatus.ACCEPTED)
    FinesService.Created payment(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                                 @Valid @RequestBody PaymentRequest request) {
        return service.requestPayment(id, jwt.getSubject(), request.amount(), request.currency(),
                request.idempotencyKey());
    }

    @PostMapping("/admin/reviews/{id}/assignment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                @Valid @RequestBody AssignmentRequest request) {
        service.assignReview(id, jwt.getSubject(), request.officerId());
    }

    @PostMapping("/reviews/{id}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt,
                @Valid @RequestBody DecisionRequest request) {
        service.decideReview(id, jwt.getSubject(), request.decision(), request.reason());
    }

    record ReviewRequest(@NotBlank @Size(max = 2000) String reason) {}
    record PaymentRequest(@NotNull @DecimalMin(value = "0.01") @Digits(integer = 17, fraction = 2)
                          BigDecimal amount,
                          @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
                          @NotBlank @Size(max = 100) String idempotencyKey) {}
    record AssignmentRequest(@NotBlank @Size(max = 100) String officerId) {}
    record DecisionRequest(@NotBlank @Pattern(regexp = "APPROVED|REJECTED") String decision,
                           @NotBlank @Size(max = 2000) String reason) {}
}
