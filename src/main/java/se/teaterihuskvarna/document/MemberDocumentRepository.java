package se.teaterihuskvarna.document;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/// Reads and writes member documents. Package private, so only
/// [MemberDocumentService] can reach the table:
/// `docs/decisions/0014-one-service-layer-two-adapters.md`.
interface MemberDocumentRepository extends JpaRepository<MemberDocument, Long> {

    /// Every column but `content`, so a list never reads the files.
    ///
    /// @return every document, by kind, newest first within a kind
    @Query("""
            select new se.teaterihuskvarna.document.DocumentSummary(
                d.id, d.title, d.kind, d.filename, d.sizeBytes, d.publishedOn, d.uploadedAt)
            from MemberDocument d
            order by d.kind, d.publishedOn desc, d.uploadedAt desc, d.id desc
            """)
    List<DocumentSummary> findSummaries();

    /// Every column but `content`, as [#findSummaries] reads them.
    ///
    /// @param id the document
    /// @return the document without its file, or empty
    @Query("""
            select new se.teaterihuskvarna.document.DocumentSummary(
                d.id, d.title, d.kind, d.filename, d.sizeBytes, d.publishedOn, d.uploadedAt)
            from MemberDocument d
            where d.id = :id
            """)
    Optional<DocumentSummary> findSummary(@Param("id") long id);

    /// The name and the file, without the entity: Hibernate keeps a second copy
    /// of an entity it has loaded, to compare it with later, and a file can be
    /// 10 MB.
    ///
    /// @param id the document
    /// @return the document's name and file, or empty
    @Query("select d.filename as filename, d.content as content from MemberDocument d where d.id = :id")
    Optional<StoredFile> findFile(@Param("id") long id);

    /// Deletes without loading the row, and so without reading the file.
    ///
    /// @param id the document
    /// @return how many rows were deleted, 0 or 1
    @Modifying
    @Query("delete from MemberDocument d where d.id = :id")
    int deleteDocument(@Param("id") long id);

    /// What a download needs of a row.
    interface StoredFile {

        /// @return the sanitised file name
        String getFilename();

        /// @return the PDF as it was read, not a copy
        byte[] getContent();
    }
}
