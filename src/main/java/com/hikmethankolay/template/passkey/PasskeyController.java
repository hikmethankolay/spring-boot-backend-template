package com.hikmethankolay.template.passkey;

import com.hikmethankolay.template.common.ApiDocs;
import com.hikmethankolay.template.passkey.dto.AddPasskeyRequest;
import com.hikmethankolay.template.passkey.dto.PasskeyOptionsRequest;
import com.hikmethankolay.template.passkey.dto.PasskeyResponse;
import com.hikmethankolay.template.passkey.dto.RemovePasskeyRequest;
import com.hikmethankolay.template.security.TokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Adds, lists and removes the caller's passkeys. Signing in with one is in {@code AuthController}. */
@RestController
@RequestMapping("/api/v1/users/me/passkeys")
@Tag(name = "Passkeys")
public class PasskeyController {

    private final PasskeyService passkeys;

    /**
     * Creates the controller.
     *
     * @param passkeys passkey logic
     */
    public PasskeyController(PasskeyService passkeys) {
        this.passkeys = passkeys;
    }

    /**
     * Lists the caller's passkeys.
     *
     * @param jwt the caller's token
     * @return the passkeys, oldest first
     */
    @GetMapping
    @Operation(operationId = "listPasskeys", summary = "List your passkeys", description = "Oldest first.")
    @ApiResponse(
            responseCode = "200",
            description = "The passkeys",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = PasskeyResponse.class))))
    public List<PasskeyResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return passkeys.list(TokenService.userId(jwt));
    }

    /**
     * Starts adding a passkey.
     *
     * @param jwt     the caller's token
     * @param request the caller's password, and a code when two-factor authentication is on
     * @return the browser's options
     */
    @PostMapping("/options")
    @Operation(
            operationId = "createPasskeyOptions",
            summary = "Start adding a passkey",
            description = "Pass the response to `PublicKeyCredential.parseCreationOptionsFromJSON()` and the result to "
                    + "`navigator.credentials.create()`, then send the new credential to `POST "
                    + "/api/v1/users/me/passkeys` within 5 minutes. A passkey signs in without an authenticator code, "
                    + "so this needs the password, and a code when two-factor authentication is on. Wrong ones count "
                    + "as failed logins: repeated failures lock the IP and the account (429).")
    @ApiResponse(
            responseCode = "200",
            description = "The WebAuthn creation options, as JSON",
            content = @Content(schema = @Schema(type = "object")))
    @ApiResponse(
            responseCode = "400",
            description = "Invalid input (see `errors`), or the password or code is wrong",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "409",
            description = "You already have the most passkeys allowed",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = "Temporarily unavailable because Redis cannot be reached",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public Map<String, Object> options(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasskeyOptionsRequest request) {
        return passkeys.creationOptions(TokenService.userId(jwt), request.currentPassword(), request.code());
    }

    /**
     * Stores the passkey the browser created.
     *
     * @param jwt     the caller's token
     * @param request its name and the browser's credential
     * @return the passkey
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "addPasskey",
            summary = "Finish adding a passkey",
            description = "Takes the credential created with the options of `POST /api/v1/users/me/passkeys/options`. "
                    + "You get an email about it.")
    @ApiResponse(
            responseCode = "201",
            description = "Passkey added",
            content = @Content(schema = @Schema(implementation = PasskeyResponse.class)))
    @ApiResponse(
            responseCode = "400",
            description = "Invalid input (see `errors`), or the passkey does not verify or its options expired",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "409",
            description = "You already have the most passkeys allowed, or this one is already stored",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = "Temporarily unavailable because Redis cannot be reached",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public PasskeyResponse add(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddPasskeyRequest request) {
        return passkeys.add(TokenService.userId(jwt), request);
    }

    /**
     * Removes one of the caller's passkeys.
     *
     * @param jwt     the caller's token
     * @param id      the passkey
     * @param request the caller's password
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "removePasskey",
            summary = "Remove a passkey",
            description = "It can no longer sign in; sessions it opened go on. Needs the password, so the account "
                    + "always keeps a way to sign in. Wrong passwords count as failed logins: repeated failures lock "
                    + "the IP and the account (429).")
    @ApiResponse(responseCode = "204", description = "The passkey is removed")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid input (see `errors`), or the password is wrong",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "404",
            description = "You have no passkey with this id",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = "Temporarily unavailable because the failed-login counters cannot be checked",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public void remove(
            @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @Valid @RequestBody RemovePasskeyRequest request) {
        passkeys.remove(TokenService.userId(jwt), id, request.currentPassword());
    }
}
