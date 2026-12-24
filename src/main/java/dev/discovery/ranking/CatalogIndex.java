package dev.discovery.ranking;

import dev.discovery.catalog.CatalogRepository;
import dev.discovery.catalog.Title;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.BoostQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.stereotype.Component;

@Component
@DependsOnDatabaseInitialization
public class CatalogIndex implements AutoCloseable {
    private static final int CANDIDATE_LIMIT = 100;
    private static final int RECOMMENDATION_LIMIT = 100;
    private static final int RRF_OFFSET = 60;
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Map<String, List<String>> GENRE_ALIASES = Map.of(
            "spaceships", List.of("science fiction"),
            "robots", List.of("science fiction"),
            "scifi", List.of("science fiction"),
            "sci", List.of("science fiction"),
            "cartoons", List.of("animation", "animated"),
            "funny", List.of("comedy"),
            "scary", List.of("horror"),
            "romantic", List.of("romance", "romantic"),
            "detective", List.of("crime", "mystery")
    );

    private final Analyzer analyzer = new StandardAnalyzer();
    private final ByteBuffersDirectory directory = new ByteBuffersDirectory();
    private final DirectoryReader reader;
    private final IndexSearcher searcher;
    private final Map<String, IndexedTitle> titles;

    @Autowired
    public CatalogIndex(CatalogRepository repository) throws IOException {
        this(repository.indexSnapshot());
    }

    CatalogIndex(List<Title> snapshot) throws IOException {
        try {
            titles = snapshot.stream().map(this::features)
                    .collect(Collectors.toUnmodifiableMap(title -> title.title().id(), Function.identity()));
            try (var writer = new IndexWriter(directory, new IndexWriterConfig(analyzer))) {
                for (var title : snapshot) {
                    writer.addDocument(document(title));
                }
            }
            reader = DirectoryReader.open(directory);
            searcher = new IndexSearcher(reader);
            searcher.setSimilarity(new BM25Similarity());
        } catch (IOException | RuntimeException exception) {
            directory.close();
            analyzer.close();
            throw exception;
        }
    }

    public List<String> tokenize(String text) {
        var tokens = new ArrayList<String>();
        try (var stream = analyzer.tokenStream("title", foldAccents(text))) {
            var term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                tokens.add(term.toString());
            }
            stream.end();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return List.copyOf(tokens);
    }

    public List<String> search(List<String> tokens) {
        var fused = fusedScores(lexicalCandidates(tokens), featureCandidates(tokens));
        String phrase = String.join(" ", tokens);
        return fused.entrySet().stream()
                .map(entry -> rerank(titles.get(entry.getKey()), entry.getValue(), phrase, tokens))
                .sorted(ScoredTitle.ORDER)
                .map(ScoredTitle::id)
                .toList();
    }

    List<String> featureCandidates(List<String> tokens) {
        var queryWeights = FeatureVector.weights(tokens, 1);
        tokens.stream().filter(GENRE_ALIASES::containsKey)
                .flatMap(token -> GENRE_ALIASES.get(token).stream())
                .forEach(alias -> FeatureVector.add(queryWeights, tokenize(alias), 0.8));
        var queryFeatures = FeatureVector.of(queryWeights);
        return titles.values().stream()
                .map(title -> new ScoredTitle(title.title().id(), queryFeatures.cosine(title.searchFeatures())))
                .filter(candidate -> candidate.score() > 0)
                .sorted(ScoredTitle.ORDER)
                .limit(CANDIDATE_LIMIT)
                .map(ScoredTitle::id)
                .toList();
    }

    static Map<String, Double> fusedScores(List<String> lexical, List<String> features) {
        var fused = new HashMap<String, Double>();
        addRanks(fused, lexical, 0.65);
        addRanks(fused, features, 0.35);
        return fused;
    }

    public String titleName(String id) {
        return titles.get(id).title().name();
    }

    public List<String> recommend(String anchorId, Set<String> watched) {
        var anchor = titles.get(anchorId);
        return titles.values().stream()
                .filter(candidate -> !watched.contains(candidate.title().id()))
                .map(candidate -> recommendationScore(anchor, candidate))
                .filter(candidate -> candidate.score() > 0)
                .sorted(ScoredTitle.ORDER)
                .limit(RECOMMENDATION_LIMIT)
                .map(ScoredTitle::id)
                .toList();
    }

    private ScoredTitle recommendationScore(IndexedTitle anchor, IndexedTitle candidate) {
        double genreAffinity = anchor.genres().cosine(candidate.genres());
        Integer anchorYear = anchor.title().releaseYear();
        Integer candidateYear = candidate.title().releaseYear();
        double eraAffinity = anchorYear == null || candidateYear == null
                ? 0 : 1.0 / (1.0 + Math.abs(anchorYear - candidateYear));
        return new ScoredTitle(candidate.title().id(), genreAffinity * (0.9 + 0.1 * eraAffinity));
    }

    List<String> lexicalCandidates(List<String> tokens) {
        var query = new BooleanQuery.Builder();
        for (String token : tokens.stream().distinct().toList()) {
            addTerm(query, "title", token, 5);
            addTerm(query, "genres", token, 2);
            addTerm(query, "description", token, 1);
            addTerm(query, "year", token, 1);
        }
        try {
            var documents = searcher.storedFields();
            var result = new ArrayList<String>();
            for (var hit : searcher.search(query.build(), CANDIDATE_LIMIT).scoreDocs) {
                result.add(documents.document(hit.doc).get("id"));
            }
            return result;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void addTerm(BooleanQuery.Builder query, String field, String value, float boost) {
        var term = new TermQuery(new Term(field, value));
        query.add(new BoostQuery(term, boost), BooleanClause.Occur.SHOULD);
    }

    private static void addRanks(Map<String, Double> scores, List<String> ranked, double weight) {
        for (int rank = 0; rank < ranked.size(); rank++) {
            double score = 100 * weight / (RRF_OFFSET + rank + 1);
            scores.merge(ranked.get(rank), score, Double::sum);
        }
    }

    private static ScoredTitle rerank(IndexedTitle title, double score, String phrase, List<String> tokens) {
        if (title.normalizedName().equals(phrase)) {
            score += 2;
        } else if (title.normalizedName().startsWith(phrase + " ")) {
            score += 0.5;
        }
        Integer year = title.title().releaseYear();
        if (year != null && tokens.contains(year.toString())) {
            score += 0.2;
        }
        return new ScoredTitle(title.title().id(), score);
    }

    private IndexedTitle features(Title title) {
        var name = tokenize(title.name());
        var search = FeatureVector.weights(name, 2);
        FeatureVector.add(search, tokenize(title.description()), 0.5);
        FeatureVector.add(search, tokenize(String.join(" ", title.genres())), 2);
        if (title.releaseYear() != null) {
            FeatureVector.add(search, List.of(title.releaseYear().toString()), 1);
        }
        var normalizedGenres = title.genres().stream()
                .map(genre -> String.join(" ", tokenize(genre)))
                .filter(genre -> !genre.isBlank())
                .toList();
        return new IndexedTitle(title, String.join(" ", name), FeatureVector.of(search),
                FeatureVector.of(FeatureVector.weights(normalizedGenres, 1)));
    }

    private static Document document(Title title) {
        var document = new Document();
        document.add(new StringField("id", title.id(), Field.Store.YES));
        document.add(new TextField("title", foldAccents(title.name()), Field.Store.NO));
        document.add(new TextField("genres", foldAccents(String.join(" ", title.genres())), Field.Store.NO));
        document.add(new TextField("description", foldAccents(title.description()), Field.Store.NO));
        if (title.releaseYear() != null) {
            document.add(new StringField("year", title.releaseYear().toString(), Field.Store.NO));
        }
        return document;
    }

    private static String foldAccents(String text) {
        return ACCENTS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD)).replaceAll("");
    }

    @Override
    @PreDestroy
    public void close() throws IOException {
        try (analyzer; directory; reader) {
            // The resources close in reverse order so the reader releases the directory first.
        }
    }

    private record IndexedTitle(Title title, String normalizedName, FeatureVector searchFeatures, FeatureVector genres) {}

    private record ScoredTitle(String id, double score) {
        private static final Comparator<ScoredTitle> ORDER = Comparator.comparingDouble(ScoredTitle::score)
                .reversed().thenComparing(ScoredTitle::id);
    }
}
