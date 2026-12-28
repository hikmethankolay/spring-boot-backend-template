package com.hikmethankolay.template.file;

import com.hikmethankolay.template.common.ApiDocs;
import com.hikmethankolay.template.common.SortableBy;
import com.hikmethankolay.template.file.dto.FileResponse;
import com.hikmethankolay.template.security.TokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * The {@code /api/v1/files} resource: files the caller uploaded. Nobody, administrators included, can reach another
 * user's files through it. Every endpoint answers 403 unless {@code app.files.enabled} is set.
 *
 * <table>
 *   <caption>Endpoints</caption>
 *   <tr><th>Method</th><th>Path</th><th>Access</th><th>Success</th></tr>
 *   <tr><td>GET</td><td>/</td><td>authenticated</td><td>200 (paginated)</td></tr>
 *   <tr><td>POST</td><td>/</td><td>authenticated</td><td>201 + Location</td></tr>
 *   <tr><td>GET</td><td>/{id}</td><td>owner</td><td>200</td></tr>
 *   <tr><td>GET</td><td>/{id}/content</td><td>owner</td><td>200 (attachment)</td></tr>
 *   <tr><td>DELETE</td><td>/{id}</td><td>owner</td><td>204</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/v1/files")
@Tag(name = "Files")
@ApiResponse(
        responseCode = "403",
        description = "File uploads are turned off on this server",
        content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
public class FileController {

    private static final String NOT_FOUND = "The caller has no file with this id";

    private static final String STORAGE_DOWN = "The file storage is not available; retry later";

    private final FileService fileService;

    /**
     * Creates the controller.
     *
     * @param fileService file business logic
     */
    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    /**
     * Lists the caller's files.
     *
     * @param jwt      the caller's token
     * @param pageable page, size and sort order
     * @return one page of files
     */
    @GetMapping
    @Operation(operationId = "listFiles", summary = "List the current user's files")
    @ApiResponse(responseCode = "200", description = "One page of files")
    @SortableBy(FileService.SORTABLE_PROPERTIES)
    public Page<FileResponse> list(
            @AuthenticationPrincipal Jwt jwt,
            @ParameterObject @PageableDefault(size = 20, sort = "id") Pageable pageable) {
        return fileService.list(TokenService.userId(jwt), pageable);
    }

    /**
     * Uploads a file.
     *
     * @param jwt  the caller's token
     * @param file the file
     * @return {@code 201 Created} with the file's metadata and a {@code Location} header pointing to it
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "uploadFile",
            summary = "Upload a file",
            description = "Accepts PNG, JPEG, GIF, WebP and PDF, recognized by their contents.")
    @ApiResponse(
            responseCode = "201",
            description = "File stored",
            headers =
                    @Header(
                            name = HttpHeaders.LOCATION,
                            description = "URL of the new file",
                            schema = @Schema(type = "string", format = "uri")),
            content = @Content(schema = @Schema(implementation = FileResponse.class)))
    @ApiResponse(
            responseCode = "409",
            description = "You already have the most files allowed",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "413",
            description = "The file is too large",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "415",
            description = "The file is not of an accepted type, or the request is not multipart",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = STORAGE_DOWN,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<FileResponse> upload(
            @AuthenticationPrincipal Jwt jwt, @RequestPart("file") MultipartFile file) {
        FileResponse stored = fileService.upload(TokenService.userId(jwt), file);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(stored.id())
                .toUri();
        return ResponseEntity.created(location).body(stored);
    }

    /**
     * Returns one of the caller's files, without its contents.
     *
     * @param jwt the caller's token
     * @param id  file id
     * @return the file's metadata
     */
    @GetMapping("/{id}")
    @Operation(operationId = "getFile", summary = "Get a file's metadata")
    @ApiResponse(
            responseCode = "200",
            description = "The file",
            content = @Content(schema = @Schema(implementation = FileResponse.class)))
    @ApiResponse(
            responseCode = "404",
            description = NOT_FOUND,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public FileResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        return fileService.get(TokenService.userId(jwt), id);
    }

    /**
     * Downloads one of the caller's files. Always an attachment of type {@code application/octet-stream}, whatever the
     * file is, so a browser never renders an uploaded file on the API's origin.
     *
     * @param jwt the caller's token
     * @param id  file id
     * @return the contents
     */
    @GetMapping(path = "/{id}/content", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Operation(operationId = "downloadFile", summary = "Download a file")
    @ApiResponse(
            responseCode = "200",
            description = "The contents, as an attachment",
            headers =
                    @Header(
                            name = HttpHeaders.CONTENT_DISPOSITION,
                            description = "The file name",
                            schema = @Schema(type = "string")),
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_OCTET_STREAM_VALUE,
                            schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(
            responseCode = "404",
            description = NOT_FOUND,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = STORAGE_DOWN,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<Resource> download(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        FileService.Download download = fileService.download(TokenService.userId(jwt), id);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(download.file().name(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(download.file().size())
                .body(new InputStreamResource(download.contents()));
    }

    /**
     * Deletes one of the caller's files.
     *
     * @param jwt the caller's token
     * @param id  file id
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteFile", summary = "Delete a file")
    @ApiResponse(responseCode = "204", description = "File deleted")
    @ApiResponse(
            responseCode = "404",
            description = NOT_FOUND,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        fileService.delete(TokenService.userId(jwt), id);
    }
}
