package gov.nasa.pds.api.registry.model;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import gov.nasa.pds.api.registry.ConnectionContext;
import gov.nasa.pds.api.registry.controllers.ProductsController;
import gov.nasa.pds.api.registry.lexer.SearchBaseListener;
import gov.nasa.pds.api.registry.lexer.SearchParser;
import gov.nasa.pds.api.registry.model.properties.PdsPropertyConstants;
import gov.nasa.pds.model.PropertiesListInner;
import jakarta.validation.constraints.NotNull;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.misc.ParseCancellationException;
import org.opensearch.OpenSearchException;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.query_dsl.BoolQuery;
import org.opensearch.client.opensearch._types.query_dsl.ExistsQuery;
import org.opensearch.client.opensearch._types.query_dsl.MatchQuery;
import org.opensearch.client.opensearch._types.query_dsl.Query;
import org.opensearch.client.opensearch._types.query_dsl.RangeQuery;
import org.opensearch.client.opensearch._types.query_dsl.SimpleQueryStringQuery;
import org.opensearch.client.opensearch._types.query_dsl.TermQuery;


public class Antlr4SearchListener extends SearchBaseListener {
  enum conjunctions {
    AND, OR
  };

  enum operation {
    eq, ge, gt, le, lt, ne
  };

  private static final Logger log = LoggerFactory.getLogger(Antlr4SearchListener.class);

  private boolean isAnyWildcard = true;
  private BoolQuery.Builder queryBuilder = new BoolQuery.Builder();
  private conjunctions conjunction = conjunctions.AND; // DEFAULT

  private final ArrayList<String> fieldNames = new ArrayList<String>();
  private final ConnectionContext connectionContext;
  private final Deque<BoolQuery.Builder> stackQueryBuilders = new ArrayDeque<BoolQuery.Builder>();
  private final Deque<conjunctions> stackConjunction = new ArrayDeque<conjunctions>();
  private final Set<String> knownFieldNames = new HashSet<String>();

  private operation operator = null;

  public Antlr4SearchListener(@NotNull ConnectionContext connectionContext) {
    super();
    this.connectionContext = connectionContext;
  }
  
  // for testing purposes only
  public Antlr4SearchListener(List<String> knownFieldNames) {
    super();
    this.connectionContext = null;
    this.knownFieldNames.addAll(knownFieldNames);
  }


  @Override
  public void enterFields(SearchParser.FieldsContext ctx) {
    this.fieldNames.clear();
    this.isAnyWildcard = true;
  }
  
  @Override
  public void exitFields(SearchParser.FieldsContext ctx) {
    String fieldname = "";
    if (ctx.FIELDNAME() != null) {
      fieldname = ctx.FIELDNAME().getText();
    }
    if (ctx.ALL() != null ) {
      fieldname = ctx.ALL().getText();
    }
    if (ctx.ANY() != null) {
      fieldname = ctx.ANY().getText();
    }
    if (this.knownFieldNames.isEmpty()) {
      try {
        for (PropertiesListInner property : ProductsController.productPropertiesList(this.connectionContext).getBody()) {
          this.knownFieldNames.add(property.getProperty());
        }
      } catch (OpenSearchException | IOException e) {
        throw new IllegalStateException("Could not load the mapping(s) from opensearch; meaning 'q=' with field names will not work", e);
      }
    }
    if (fieldname.contains("*")) {
      String theKey = fieldname.replace(".", "\\.").replace("*", ".*");
      Pattern regex = Pattern.compile(theKey);
      for (String fn : this.knownFieldNames.stream()
          .filter(s -> regex.matcher(s).matches())
          .toList()) {
        this.fieldNames.add(SearchUtil.jsonPropertyToOpenProperty(fn));
      }
      if (this.fieldNames.isEmpty()) {
        throw new ParseCancellationException("Wildcarding request '" + fieldname + "' cannot match any field names in the LDD using regular expression " + theKey);
      }
    } else {
      String registryField = fieldname;
      if (!this.knownFieldNames.contains(registryField)
          && ("metadata.label_url".equals(fieldname)
              || "metadata.ops:Label_File_Info.ops:file_ref".equals(fieldname))) {
        registryField = PdsPropertyConstants.LABEL_FILE.REF.toJsonPropertyString();
      }
      if (this.knownFieldNames.contains(registryField)) {
        this.fieldNames.add(SearchUtil.jsonPropertyToOpenProperty(registryField));
      } else {
        throw new ParseCancellationException("The request '" + fieldname + "' does not match any field name in the LDD.");
      }
    }
    this.isAnyWildcard = ctx.ALL() == null && this.fieldNames.size() > 1; 
  }
  
  @Override
  public void enterGroup(SearchParser.GroupContext ctx) {
    log.debug("Enter Group");

    this.stackConjunction.push(this.conjunction);
    this.conjunction = conjunctions.AND; // DEFAULT

    this.stackQueryBuilders.push(this.queryBuilder);
    this.queryBuilder = new BoolQuery.Builder();

  }

  @Override
  public void exitGroup(SearchParser.GroupContext ctx) {

    log.debug("Exit Group");

    BoolQuery.Builder upperBoolQueryBuilder = this.stackQueryBuilders.pop();
    this.conjunction = this.stackConjunction.pop();

    Query innerQuery = this.queryBuilder.build().toQuery();
    if (ctx.NOT() != null) {
      upperBoolQueryBuilder.mustNot(innerQuery);
    } else {
      if (this.conjunction == conjunctions.AND) {
        upperBoolQueryBuilder.must(innerQuery);
      } else {
        upperBoolQueryBuilder.should(innerQuery);
      }
    }

    this.queryBuilder = upperBoolQueryBuilder;

  }

  @Override
  public void enterAndStatement(SearchParser.AndStatementContext ctx) {
    log.debug("Enter AndStatement");
    this.conjunction = conjunctions.AND;
  }

  @Override
  public void enterOrStatement(SearchParser.OrStatementContext ctx) {
    log.debug("Enter OrStatement");
    this.conjunction = conjunctions.OR;
  }

  @Override
  public void exitOrStatement(SearchParser.OrStatementContext ctx) {
    log.debug("Exit OrStatement");
    this.queryBuilder.minimumShouldMatch("1");
  }


  @Override
  public void exitComparison(SearchParser.ComparisonContext ctx) {
    log.debug("Exit comparison");

    BoolQuery.Builder wild = new BoolQuery.Builder();
    String right;
    Query comparatorQuery = null;

    if (ctx.NUMBER() != null) {
      right = ctx.NUMBER().getSymbol().getText();
    } else if (ctx.STRINGVAL() != null) {
      right = ctx.STRINGVAL().getSymbol().getText();
      right = right.replaceAll("^\"|\"$", "");
    } else {
      throw new ParseCancellationException(
          "A right component (literal) of a comparison is neither a number or a string. Number and String are the only types supported for literals.");
    }
    if (this.isAnyWildcard) {
      wild.minimumShouldMatch("1");
    }
    for (String left : this.fieldNames) {
      if (this.operator == operation.eq || this.operator == operation.ne) {
        BoolQuery.Builder boolQueryBuilder = new BoolQuery.Builder();
        FieldValue fieldValue = new FieldValue.Builder().stringValue(right).build();
        MatchQuery matchQueryBuilder = new MatchQuery.Builder().field(left).query(fieldValue).build();
        TermQuery termQueryBulidler = new TermQuery.Builder().field(left).value(fieldValue).build();
        boolQueryBuilder.should(matchQueryBuilder.toQuery(), termQueryBulidler.toQuery());
        comparatorQuery = boolQueryBuilder.build().toQuery();

        if (this.operator == operation.ne) {
          comparatorQuery = new BoolQuery.Builder().mustNot(comparatorQuery).build().toQuery();
        }
      } else {
        RangeQuery.Builder rangeQueryBuilder = new RangeQuery.Builder();
        rangeQueryBuilder = rangeQueryBuilder.field(left);

        if (this.operator == operation.ge)
          rangeQueryBuilder.gte(JsonData.of(right));
        else if (this.operator == operation.gt)
          rangeQueryBuilder.gt(JsonData.of(right));
        else if (this.operator == operation.le)
          rangeQueryBuilder.lte(JsonData.of(right));
        else if (this.operator == operation.lt)
          rangeQueryBuilder.lt(JsonData.of(right));
        else {
          throw new ParseCancellationException("Operator " + this.operator.name()
          + " is not supported. Supported comparison operators are eq, ne, gt, gte, lt, lte.");
        }
        comparatorQuery = rangeQueryBuilder.build().toQuery();
      }
      if (this.isAnyWildcard) {
        wild.should(comparatorQuery);
      } else {
        wild.must(comparatorQuery);
      }
    }
    if (this.conjunction == conjunctions.AND) {
      this.queryBuilder.must(wild.build().toQuery());
    } else {
      this.queryBuilder.should(wild.build().toQuery());
    }
  }

  @Override
  public void exitExistence(SearchParser.ExistenceContext ctx) {
    BoolQuery.Builder wild = new BoolQuery.Builder();
    if (this.isAnyWildcard) {
      wild.minimumShouldMatch("1");
    }
    for (String fieldName : this.fieldNames) {
      if (this.isAnyWildcard) {
        wild.should(new ExistsQuery.Builder().field(fieldName).build().toQuery());
      } else {
        wild.must(new ExistsQuery.Builder().field(fieldName).build().toQuery());
      }
    }
    if (this.conjunction == conjunctions.AND) {
      this.queryBuilder.must(wild.build().toQuery());
    } else {
      this.queryBuilder.should(wild.build().toQuery());
    }
  }

  @Override
  public void exitLikeComparison(SearchParser.LikeComparisonContext ctx) {
    log.debug("Exit likeComparison");

    BoolQuery.Builder wild = new BoolQuery.Builder();
    String right = ctx.STRINGVAL().getText();
    right = right.replaceAll("^\"|\"$", "");  // remove the quotes

    if (this.isAnyWildcard) {
      wild.minimumShouldMatch("1");
    }
    for (String left : this.fieldNames) {
      SimpleQueryStringQuery simpleQueryString = new SimpleQueryStringQuery.Builder().fields(left)
          .query(right).fuzzyMaxExpansions(0).build();
      if (this.isAnyWildcard) {
        wild.should(simpleQueryString.toQuery());
      } else {
        wild.must(simpleQueryString.toQuery());
      }
      log.debug("Exit Like comparison: left member is {} right member is {}", left, right);
    }
    
    if (this.conjunction == conjunctions.AND) {
      this.queryBuilder.must(wild.build().toQuery());
    } else {
      this.queryBuilder.should(wild.build().toQuery());
    }

  }

  @Override
  public void enterOperator(SearchParser.OperatorContext ctx) {
    if (ctx.EQ() != null)
      this.operator = operation.eq;
    else if (ctx.GE() != null)
      this.operator = operation.ge;
    else if (ctx.GT() != null)
      this.operator = operation.gt;
    else if (ctx.LE() != null)
      this.operator = operation.le;
    else if (ctx.LT() != null)
      this.operator = operation.lt;
    else if (ctx.NE() != null)
      this.operator = operation.ne;
    else {
      log.error("Panic, there are more operators than this versionof the lexer knows about");
      throw new ParseCancellationException(); // PANIC: listener out of sync with the grammar
    }
  }

  public BoolQuery getBoolQuery() {
    log.debug("Get boolQuery");
    return this.queryBuilder.build();
  }
}
