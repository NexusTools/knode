# @nexustools/schema

Declarative object schema builder, validation, cross-field reactivity, and JSON/Binary serialization for Kotlin/JS and Node.js/Browser TypeScript applications.

## Installation

```bash
npm install @nexustools/schema
```

## Quick Start

```ts
import {
  objectSchema,
  SchemaCondition,
  SchemaConstraintTarget,
  SchemaJsonCodec,
  SchemaRegistry,
  SchemaValidator
} from '@nexustools/schema';

const userSchema = objectSchema('user_profile', 'User Profile', undefined, 1, (b) => {
  b.stringField('name', 'Name', undefined, '', 'Enter name', undefined, false, 4, false, [], undefined, [], undefined, undefined, false, true, [SchemaValidator.minLength(2)]);
  b.intField('age', 'Age', undefined, 18, 0, 150);
  b.booleanField('newsletter', 'Subscribe');
  b.stringField('email', 'Email', undefined, '', 'name@example.com', undefined, false, 4, false, [], undefined, [], undefined, undefined, false, false, [], [], SchemaCondition.isTrue('newsletter'));
});

const defaults = userSchema.resolveDefaults();
const validation = userSchema.validateValues({ name: 'Ada', age: 30, newsletter: true, email: 'ada@example.com' });
const json = SchemaJsonCodec.toJsonSchema(userSchema);
```
