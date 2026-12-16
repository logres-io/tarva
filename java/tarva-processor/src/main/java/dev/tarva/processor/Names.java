package dev.tarva.processor;

/// Fully qualified names of the annotations and types the processor reads or writes. The
/// processor depends on nothing but the JDK, so it reads annotations by name.
final class Names {

  static final String MODEL_PACKAGE = "dev.tarva.database.model";
  static final String MODEL = MODEL_PACKAGE + ".Model";
  static final String ULID_KEY = MODEL_PACKAGE + ".UlidKey";
  static final String SOFT_DELETES = MODEL_PACKAGE + ".SoftDeletes";
  static final String VERSION = MODEL_PACKAGE + ".Version";
  static final String DB_DEFAULT = MODEL_PACKAGE + ".DbDefault";
  static final String BELONGS_TO = MODEL_PACKAGE + ".BelongsTo";
  static final String HAS_ONE = MODEL_PACKAGE + ".HasOne";
  static final String HAS_MANY = MODEL_PACKAGE + ".HasMany";
  static final String BELONGS_TO_MANY = MODEL_PACKAGE + ".BelongsToMany";
  static final String MORPH_ONE = MODEL_PACKAGE + ".MorphOne";
  static final String MORPH_MANY = MODEL_PACKAGE + ".MorphMany";
  static final String MORPH_TO_MANY = MODEL_PACKAGE + ".MorphToMany";
  static final String HAS_ONE_THROUGH = MODEL_PACKAGE + ".HasOneThrough";
  static final String HAS_MANY_THROUGH = MODEL_PACKAGE + ".HasManyThrough";
  static final String COUNT = MODEL_PACKAGE + ".Count";
  static final String SUM = MODEL_PACKAGE + ".Sum";
  static final String AVG = MODEL_PACKAGE + ".Avg";
  static final String MIN = MODEL_PACKAGE + ".Min";
  static final String MAX = MODEL_PACKAGE + ".Max";
  static final String EXISTS = MODEL_PACKAGE + ".Exists";
  static final String JSON_COLUMN = MODEL_PACKAGE + ".JsonColumn";
  static final String COLUMN = "dev.tarva.database.Column";
  static final String NULLABLE = "org.jspecify.annotations.Nullable";
  static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";

  static final String MODEL_META = MODEL_PACKAGE + ".ModelMeta";
  static final String RELATION = MODEL_PACKAGE + ".Relation";
  static final String RELATION_COUNT = MODEL_PACKAGE + ".RelationCount";
  static final String RELATION_AGGREGATE = MODEL_PACKAGE + ".RelationAggregate";
  static final String AGGREGATE_KIND = MODEL_PACKAGE + ".AggregateKind";
  static final String KEY_TYPE = MODEL_PACKAGE + ".KeyType";
  static final String COMPONENTS = MODEL_PACKAGE + ".Components";
  static final String MODEL_JSON_WRITER = MODEL_PACKAGE + ".ModelJsonWriter";
  static final String TYPED_COLUMN = MODEL_PACKAGE + ".TypedColumn";
  static final String STRING_COLUMN = MODEL_PACKAGE + ".StringColumn";
  static final String TEMPORAL_COLUMN = MODEL_PACKAGE + ".TemporalColumn";
  static final String ENCRYPTED_COLUMN = MODEL_PACKAGE + ".EncryptedColumn";
  static final String ENCRYPTED = "dev.tarva.crypt.Encrypted";
  static final String PASSWORD_HASH = "dev.tarva.hash.PasswordHash";
  static final String ROW = "dev.tarva.database.Row";
  static final String ROW_MAPPER = "dev.tarva.database.RowMapper";
  static final String VALUES = "dev.tarva.database.Values";
  static final String DB = "dev.tarva.database.DB";
  static final String DATABASE = "dev.tarva.database.Database";
  static final String SQL_PACKAGE = "dev.tarva.database.sql";
  static final String SQL_QUERIES = SQL_PACKAGE + ".SqlQueries";
  static final String SQL = SQL_PACKAGE + ".Sql";
  static final String SQL_FILE = SQL_PACKAGE + ".SqlFile";
  static final String SQL_SUPPORT = SQL_PACKAGE + ".SqlSupport";
  static final String LIST = "java.util.List";
  static final String OPTIONAL = "java.util.Optional";
  static final String STREAM = "java.util.stream.Stream";
  static final String COLLECTION = "java.util.Collection";
  static final String MAP = "java.util.Map";
  static final String LINKED_HASH_MAP = "java.util.LinkedHashMap";
  static final String COLLECTIONS = "java.util.Collections";

  static final String VALIDATION_PACKAGE = "dev.tarva.validation";
  static final String INPUT = VALIDATION_PACKAGE + ".Input";
  static final String QUERY_INPUT = VALIDATION_PACKAGE + ".QueryInput";
  static final String FIELD = VALIDATION_PACKAGE + ".Field";
  static final String FILL = VALIDATION_PACKAGE + ".Fill";
  static final String TRANSFORM = VALIDATION_PACKAGE + ".Transform";
  static final String TRANSFORM_KIND = VALIDATION_PACKAGE + ".TransformKind";
  static final String TRANSFORMS = VALIDATION_PACKAGE + ".Transforms";
  static final String DEFAULT = VALIDATION_PACKAGE + ".Default";
  static final String FORM_REQUEST = VALIDATION_PACKAGE + ".FormRequest";
  static final String SOMETIMES = VALIDATION_PACKAGE + ".Sometimes";
  static final String INPUT_META = VALIDATION_PACKAGE + ".InputMeta";
  static final String INPUT_DATA = VALIDATION_PACKAGE + ".InputData";
  static final String INPUT_FIELD = VALIDATION_PACKAGE + ".InputField";
  static final String FIELD_TYPE = VALIDATION_PACKAGE + ".FieldType";
  static final String VALIDATION_ERRORS = VALIDATION_PACKAGE + ".ValidationErrors";
  static final String BIND = VALIDATION_PACKAGE + ".Bind";
  static final String QUERY_BIND = VALIDATION_PACKAGE + ".QueryBind";
  static final String CONVERT = VALIDATION_PACKAGE + ".Convert";
  static final String CONVERTER = VALIDATION_PACKAGE + ".Converter";

  private Names() {}
}
