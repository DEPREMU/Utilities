## Graphify Usage

Use Graphify as the primary architectural discovery tool
when working on tasks involving:

- Adding, modifying or removing API endpoints.
- Database models, schemas, migrations or queries.
- Cross-module dependencies.
- Authentication and authorization.
- Background jobs and service integrations.
- Refactoring shared components.
- Changes that may affect multiple workspaces or services.

Before implementing these changes:

1. Check whether `graphify-out/` exists and contains a usable graph.
2. Query Graphify to identify related components, dependencies
   and affected execution paths.
3. Read the relevant source files to verify the graph findings.
4. Implement the requested changes.
5. Update the graph when architectural changes make it stale.

For isolated changes, Graphify is optional.

Never assume graph relationships are correct without
verifying the actual source code.

## Graphify Maintenance

After modifying source code, especially when changing
architecture, dependencies, APIs, database models or
module relationships:

1. Run `graphify update .`.
2. Verify the generated graph.
3. Include updated graph files in the commit.
