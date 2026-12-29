-- Private, non-secret approved inputs exist only until the job leaves the queue.
alter table autark_os_jobs add column queued_install_json text;
