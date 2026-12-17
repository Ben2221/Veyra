package com.veyra.order.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class OrderStatusTest {

    private static final Pattern ARROW = Pattern.compile("^\\s+([A-Z_]+) --> ([A-Z_]+)", Pattern.MULTILINE);

    @Test
    void allowsExactlyTheTransitionsInTheDocumentedDiagram() throws IOException {
        // Maven runs tests in the module's directory.
        String document = Files.readString(Path.of("../../docs/order-lifecycle.md"));
        Set<String> documented = ARROW.matcher(document).results()
                .map(arrow -> arrow.group(1) + " to " + arrow.group(2)).collect(Collectors.toSet());

        Set<String> implemented = Arrays.stream(OrderStatus.values())
                .flatMap(from -> from.successors().stream().map(to -> from + " to " + to))
                .collect(Collectors.toSet());

        assertThat(implemented).isEqualTo(documented).hasSizeGreaterThan(20);
    }
}
