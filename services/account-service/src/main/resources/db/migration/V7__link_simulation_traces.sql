-- The span that requested the run, if it was recorded. The worker links to it. It is only used for
-- diagnosis.
ALTER TABLE simulation_runs ADD COLUMN trace_parent VARCHAR(55);
