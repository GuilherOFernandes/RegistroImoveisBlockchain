package br.edu.ifce.registroimoveis.blockchain.storage;

import br.edu.ifce.registroimoveis.blockchain.NodeProperties;
import br.edu.ifce.registroimoveis.blockchain.api.ApiException;
import br.edu.ifce.registroimoveis.blockchain.core.GenesisBlockFactory;
import br.edu.ifce.registroimoveis.blockchain.property.PropertyStateReconstructor;
import br.edu.ifce.registroimoveis.blockchain.replication.ProposalState;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import static java.nio.file.StandardOpenOption.*;

/** Um snapshot atômico reúne cadeia e protocolo; o marcador imutável distingue perda de estado de primeiro uso. */
@Component
public class NodeStorage implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(NodeStorage.class);
    private final NodeProperties node;
    private final ObjectMapper mapper;
    private final PropertyStateReconstructor validator;
    private final Path directory;
    private final Path file;
    private FileChannel lockChannel;
    private FileLock lock;
    private Marker marker;
    private volatile NodeSnapshot snapshot;
    private volatile String problem;
    private volatile boolean recoverable;
    private volatile br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException validationFailure;

    public NodeStorage(NodeProperties node, ObjectMapper mapper, PropertyStateReconstructor validator, GenesisBlockFactory genesis) {
        this.node = node; this.validator = validator;
        this.mapper = mapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        directory = node.storageDirectory().toAbsolutePath().normalize(); file = directory.resolve("state.json");
        try {
            Files.createDirectories(directory);
            lockChannel = FileChannel.open(directory.resolve("node.lock"), CREATE, WRITE);
            lock = lockChannel.tryLock();
            if (lock == null) { throw new IOException("Volume já está em uso por outro processo."); }
            Path identity = directory.resolve("initialized.json");
            if (!Files.exists(identity)) {
                try (var files = Files.list(directory)) {
                    if (files.anyMatch(path -> !path.getFileName().toString().equals("node.lock"))) {
                        throw new IOException("Diretório não vazio sem marcador de inicialização.");
                    }
                }
                marker = new Marker(1, node.id(), node.role(), UUID.randomUUID().toString());
                atomicWrite(identity, this.mapper.writeValueAsBytes(marker));
                var initial = new NodeSnapshot(1, node.id(), node.role(), marker.storageEpoch(),
                        node.role() == NodeProperties.Role.REPLICA, null, List.of(genesis.create()), List.of());
                save(initial);
            } else {
                marker = this.mapper.readValue(Files.readAllBytes(identity), Marker.class);
                validateMarker();
                if (!Files.isRegularFile(file)) { throw new IOException("Snapshot ausente após inicialização anterior."); }
                snapshot = this.mapper.readValue(Files.readAllBytes(file), NodeSnapshot.class);
                validateMetadata(snapshot);
                recoverable = true; // Apenas JSON legível com metadados coerentes permite comparação dos hashes originais.
                validator.reconstruct(snapshot.chain());
                problem = null;
                recoverable = false;
            }
        } catch (Exception failure) {
            if (failure instanceof br.edu.ifce.registroimoveis.blockchain.property.PropertyDomainException detail) { validationFailure = detail; }
            problem = "Armazenamento inválido: " + failure.getClass().getSimpleName();
            LOG.error("Nó {} bloqueado: {}. O arquivo original foi preservado.", node.id(), problem);
        }
    }

    public NodeSnapshot snapshot() { return snapshot; }
    public boolean valid() { return problem == null && snapshot != null; }
    public boolean recoverable() { return recoverable && snapshot != null; }
    public String problem() { return problem; }
    public String epoch() { return marker == null ? null : marker.storageEpoch(); }
    public Path file() { return file; }
    public void requireValid() {
        if (!valid()) { throw new ApiException(500, "INTEGRIDADE_INVALIDA", "O armazenamento local está bloqueado; consulte o estado do nó.", null, validationFailure); }
    }

    public void validateMetadata(NodeSnapshot state) {
        validateMarker();
        if (state == null || state.version() != 1 || !node.id().equals(state.nodeId()) || node.role() != state.role()
                || !marker.storageEpoch().equals(state.storageEpoch()) || state.chain().isEmpty()) {
            throw new IllegalArgumentException("Identidade ou formato do snapshot incompatível.");
        }
        if (state.coordinatorEpoch() != null) { UUID.fromString(state.coordinatorEpoch()); }
        var ids = new HashSet<String>(); int active = 0;
        for (var item : state.proposals()) {
            var p = item.proposal();
            if (p == null || p.block() == null || p.proposalId() == null || !p.proposalId().equals(p.block().hash())
                    || !p.proposalId().matches("[0-9a-f]{64}") || item.state() == null || !ids.add(p.proposalId())) {
                throw new IllegalArgumentException("Metadados de proposta inválidos.");
            }
            UUID.fromString(p.coordinatorEpoch());
            var block = p.block();
            if (!new br.edu.ifce.registroimoveis.blockchain.core.HashGenerator().generate(block.index(), block.timestamp(), block.data(), block.previousHash()).equals(block.hash())) {
                throw new IllegalArgumentException("Bloco de proposta adulterado.");
            }
            String origin = node.role() == NodeProperties.Role.COORDENADOR ? state.storageEpoch() : state.coordinatorEpoch();
            if (!p.coordinatorEpoch().equals(origin)) { throw new IllegalArgumentException("Época da proposta incompatível."); }
            if (item.state() == ProposalState.COMMIT_DECIDED && (node.role() != NodeProperties.Role.COORDENADOR || item.votes().isEmpty())) {
                throw new IllegalArgumentException("Decisão sem voto durável.");
            }
            if (item.state() == ProposalState.CONFIRMED) {
                long index = p.block().index();
                if (index <= 0 || index >= state.chain().size() || !p.proposalId().equals(state.chain().get((int) index).hash())) {
                    throw new IllegalArgumentException("Confirmação ausente da cadeia.");
                }
                if (node.role() == NodeProperties.Role.COORDENADOR && item.votes().isEmpty()) { throw new IllegalArgumentException("Confirmação sem voto."); }
            }
            if (item.state() == ProposalState.PREPARED || item.state() == ProposalState.COMMIT_DECIDED || item.resolutionRequired()) { active++; }
            if (item.state() == ProposalState.CONFIRMED && item.resolutionRequired()) { throw new IllegalArgumentException("Confirmação pendente inválida."); }
            if (item.state() == ProposalState.PREPARED || item.state() == ProposalState.COMMIT_DECIDED) {
                var proposed = new java.util.ArrayList<>(state.chain()); proposed.add(block);
                validator.reconstruct(proposed);
            }
            var voters = new HashSet<String>();
            for (var vote : item.votes()) {
                UUID.fromString(vote.nodeEpoch());
                if (vote.nodeId() == null || vote.nodeId().equals(node.id()) && node.role() == NodeProperties.Role.COORDENADOR
                        || !voters.add(vote.nodeId()) || vote.url() == null) { throw new IllegalArgumentException("Voto inválido."); }
            }
            for (String target : item.targets()) { java.net.URI.create(target); }
        }
        if (active > 1) { throw new IllegalArgumentException("Mais de uma proposta ativa."); }
        for (int i = 1; i < state.chain().size(); i++) {
            var block = state.chain().get(i);
            if (state.proposals().stream().noneMatch(item -> item.state() == ProposalState.CONFIRMED
                    && item.proposal().block().index() == block.index() && item.proposal().proposalId().equals(block.hash()))) {
                throw new IllegalArgumentException("Bloco confirmado sem metadados de confirmação.");
            }
        }
    }

    public synchronized void save(NodeSnapshot next) { write(next, false); }
    public synchronized void recover(NodeSnapshot next) { write(next, true); }
    private void write(NodeSnapshot next, boolean recovery) {
        try {
            if (lock == null || !lock.isValid()) { throw new IOException("Volume sem bloqueio exclusivo."); }
            validateMetadata(next); validator.reconstruct(next.chain());
            if (recovery && problem != null && Files.exists(file)) {
                Path evidence = directory.resolve("state.corrupt." + UUID.randomUUID() + ".json");
                Files.copy(file, evidence);
                try (var channel = FileChannel.open(evidence, WRITE)) { channel.force(true); }
                syncDirectory();
                LOG.warn("Evidência de corrupção preservada em {}.", evidence.getFileName());
            }
            atomicWrite(file, mapper.writeValueAsBytes(next));
            snapshot = next; problem = null; recoverable = false; validationFailure = null;
        } catch (Exception failure) {
            problem = "Falha de persistência: " + failure.getClass().getSimpleName(); recoverable = false;
            validationFailure = null;
            LOG.error("Nó {} bloqueado após falha de persistência ({}).", node.id(), failure.getClass().getName());
            throw new ApiException(503, "ARMAZENAMENTO_INDISPONIVEL", "Não foi possível concluir a gravação durável. O nó exige verificação.", null, failure);
        }
    }

    /** Sem fallback não atômico: plataformas sem ATOMIC_MOVE ou fsync de diretório falham explicitamente. */
    protected void atomicWrite(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(directory, ".snapshot-", ".tmp");
        try {
            try (var channel = FileChannel.open(temporary, WRITE, TRUNCATE_EXISTING)) {
                var buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) { channel.write(buffer); }
                channel.force(true);
            }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            syncDirectory();
        } finally { Files.deleteIfExists(temporary); }
    }
    private void syncDirectory() throws IOException {
        try (var channel = FileChannel.open(directory, READ)) { channel.force(true); }
    }
    private void validateMarker() {
        if (marker == null || marker.version() != 1 || !node.id().equals(marker.nodeId()) || marker.role() != node.role()) {
            throw new IllegalArgumentException("Marcador de armazenamento incompatível.");
        }
        UUID.fromString(marker.storageEpoch());
    }
    @Override @PreDestroy public void close() throws IOException {
        if (lock != null && lock.isValid()) { lock.release(); }
        if (lockChannel != null) { lockChannel.close(); }
    }
    public record Marker(int version, String nodeId, NodeProperties.Role role, String storageEpoch) { }
}
