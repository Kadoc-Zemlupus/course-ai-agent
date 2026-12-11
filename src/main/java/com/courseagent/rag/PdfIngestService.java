package com.courseagent.rag;

import com.courseagent.config.AppProperties;
import com.courseagent.domain.CourseDocument;
import com.courseagent.domain.KnowledgeChunk;
import com.courseagent.mapper.CourseDocumentMapper;
import com.courseagent.mapper.KnowledgeChunkMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scans course-ppt/<COURSE_CODE>/*.pdf, computes SHA-256 for idempotent incremental ingestion,
 * extracts text page-by-page OUTSIDE any DB transaction (prevents long-held connections over WAN),
 * and persists chunks via chunked multi-row batch INSERT (50 rows/batch, safe for 2GB MySQL servers).
 */
@Service
public class PdfIngestService {

    private static final Logger log = LoggerFactory.getLogger(PdfIngestService.class);
    private static final int BATCH_SIZE = 50;

    private final AppProperties appProperties;
    private final CourseDocumentMapper documentMapper;
    private final KnowledgeChunkMapper chunkMapper;
    private final ChunkingService chunkingService;
    private final HybridRagService hybridRagService;
    private final TransactionTemplate transactionTemplate;
    private final AtomicBoolean ingesting = new AtomicBoolean(false);

    public PdfIngestService(AppProperties appProperties,
                            CourseDocumentMapper documentMapper,
                            KnowledgeChunkMapper chunkMapper,
                            ChunkingService chunkingService,
                            HybridRagService hybridRagService,
                            TransactionTemplate transactionTemplate) {
        this.appProperties = appProperties;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.chunkingService = chunkingService;
        this.hybridRagService = hybridRagService;
        this.transactionTemplate = transactionTemplate;
    }

    public IngestSummary ingestDirectory(String targetCourseCode, boolean forceReindex) {
        if (!ingesting.compareAndSet(false, true)) {
            throw new IllegalStateException("PDF ingestion is already running. Please wait for it to finish.");
        }
        try {
            return doIngestDirectory(targetCourseCode, forceReindex);
        } finally {
            ingesting.set(false);
        }
    }

    private IngestSummary doIngestDirectory(String targetCourseCode, boolean forceReindex) {
        long startMs = System.currentTimeMillis();
        Path root = Path.of(appProperties.getCoursePptDir());
        if (!Files.isDirectory(root)) {
            throw new IllegalStateException("Course PPT directory not found: " + root.toAbsolutePath());
        }

        List<Path> courseDirs;
        try (Stream<Path> s = Files.list(root)) {
            courseDirs = s.filter(Files::isDirectory)
                    .filter(dir -> targetCourseCode == null || targetCourseCode.isBlank()
                            || "ALL".equalsIgnoreCase(targetCourseCode)
                            || dir.getFileName().toString().equalsIgnoreCase(targetCourseCode))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to list course directories: " + root, e);
        }

        int scanned = 0;
        int ingested = 0;
        int skipped = 0;
        int chunksInserted = 0;
        List<String> details = new ArrayList<>();

        for (Path courseDir : courseDirs) {
            String courseCode = courseDir.getFileName().toString().toUpperCase();
            List<Path> pdfFiles;
            try (Stream<Path> s = Files.list(courseDir)) {
                pdfFiles = s.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".pdf"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .toList();
            } catch (IOException e) {
                throw new IllegalStateException("Failed to list PDFs in " + courseDir, e);
            }

            for (Path pdfPath : pdfFiles) {
                scanned++;
                IngestSingleResult res = ingestSinglePdf(courseCode, pdfPath, forceReindex);
                if (res.skipped()) {
                    skipped++;
                    details.add("[SKIP] " + courseCode + "/" + pdfPath.getFileName() + " (unchanged)");
                } else {
                    ingested++;
                    chunksInserted += res.chunksInserted();
                    details.add("[OK] " + courseCode + "/" + pdfPath.getFileName()
                            + " -> " + res.pages() + " pages, " + res.chunksInserted() + " chunks");
                }
            }
        }

        // Refresh in-memory Hybrid RAG index after ingestion
        hybridRagService.rebuildIndex();

        long elapsed = System.currentTimeMillis() - startMs;
        log.info("PDF ingestion finished: scanned={}, ingested={}, skipped={}, chunks={}, elapsed={}ms",
                scanned, ingested, skipped, chunksInserted, elapsed);
        return new IngestSummary(scanned, ingested, skipped, chunksInserted, elapsed, details);
    }

    /**
     * Parses PDF entirely OUTSIDE the DB transaction, then commits document + chunk batches
     * in a short atomic transaction (critical for WAN MySQL & 2GB cloud servers).
     */
    public IngestSingleResult ingestSinglePdf(String courseCode, Path pdfPath, boolean forceReindex) {
        String fileName = pdfPath.getFileName().toString();
        String fileHash = sha256(pdfPath);

        // Step 1 (no transaction held): quick idempotency check
        CourseDocument existing = documentMapper.findByCourseAndFile(courseCode, fileName);
        if (existing != null && !forceReindex && fileHash.equals(existing.getFileHash())) {
            return new IngestSingleResult(true, existing.getTotalPages(), 0);
        }

        // Step 2 (pure CPU/disk I/O, ZERO DB connection held): parse PDF & slice chunks
        ParsedPdf parsed = parsePdfOffTransaction(courseCode, fileName, pdfPath);

        // Step 3 (short atomic DB transaction): delete old doc if any + insert doc + multi-row batch insert chunks
        transactionTemplate.executeWithoutResult(status -> {
            CourseDocument old = documentMapper.findByCourseAndFile(courseCode, fileName);
            if (old != null) {
                chunkMapper.deleteByDocId(old.getId());
                documentMapper.deleteById(old.getId());
            }

            CourseDocument doc = new CourseDocument();
            doc.setCourseCode(courseCode);
            doc.setFileName(fileName);
            doc.setFileHash(fileHash);
            doc.setTotalPages(parsed.totalPages());
            doc.setChunkCount(parsed.chunks().size());
            doc.setCreatedAt(LocalDateTime.now());
            documentMapper.insert(doc);

            List<KnowledgeChunk> chunks = parsed.chunks();
            for (KnowledgeChunk c : chunks) {
                c.setDocId(doc.getId());
            }
            for (int i = 0; i < chunks.size(); i += BATCH_SIZE) {
                int end = Math.min(i + BATCH_SIZE, chunks.size());
                chunkMapper.insertBatch(chunks.subList(i, end));
            }
        });

        return new IngestSingleResult(false, parsed.totalPages(), parsed.chunks().size());
    }

    private ParsedPdf parsePdfOffTransaction(String courseCode, String fileName, Path pdfPath) {
        int chunkSize = appProperties.getRag().getChunkSize();
        int chunkOverlap = appProperties.getRag().getChunkOverlap();
        List<KnowledgeChunk> pendingChunks = new ArrayList<>();
        int totalPages;

        try (PDDocument pdf = Loader.loadPDF(pdfPath.toFile())) {
            totalPages = pdf.getNumberOfPages();
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);

            for (int page = 1; page <= totalPages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(pdf);
                List<String> pageChunks = chunkingService.chunkPageText(pageText, chunkSize, chunkOverlap);
                for (int idx = 0; idx < pageChunks.size(); idx++) {
                    KnowledgeChunk chunk = new KnowledgeChunk();
                    chunk.setCourseCode(courseCode);
                    chunk.setFileName(fileName);
                    chunk.setPageNo(page);
                    chunk.setChunkIndex(idx);
                    chunk.setContent(pageChunks.get(idx));
                    pendingChunks.add(chunk);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to parse PDF: " + pdfPath, e);
        }
        return new ParsedPdf(totalPages, pendingChunks);
    }

    private String sha256(Path file) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = Files.readAllBytes(file);
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Failed to hash file: " + file, e);
        }
    }

    private record ParsedPdf(int totalPages, List<KnowledgeChunk> chunks) {}

    public record IngestSingleResult(boolean skipped, int pages, int chunksInserted) {}
}
