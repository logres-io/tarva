package io.belac.larajava.json;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.Instant;

record StampedAsNumber(@JsonFormat(shape = JsonFormat.Shape.NUMBER) Instant at) {}
