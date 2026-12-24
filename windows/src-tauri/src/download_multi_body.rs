fn download_multi(
    app: &AppHandle,
    inner: &Arc<Mutex<Inner>>,
    id: &str,
    agent: &ureq::Agent,
    item: &DownloadItem,
    part_path: &Path,
    final_path: &Path,
    total: u64,
) -> Result<(PathBuf, u64, i64), String> {
    const STOP_FAIL: u8 = 1;
    const STOP_FALLBACK: u8 = 2;
    const STOP_PAUSE: u8 = 3;
    const STOP_CANCEL: u8 = 4;

    let fresh = build_segments(total);
    let seg_path = Arc::new(segments_path(part_path));
    let segs = Arc::new(Mutex::new(load_segments(&seg_path, &fresh)));
    {
        let file = OpenOptions::new()
            .create(true)
            .write(true)
            .open(part_path)
            .map_err(|err| err.to_string())?;
        if file.metadata().map(|meta| meta.len()).unwrap_or(0) < total {
            file.set_len(total).map_err(|err| err.to_string())?;
        }
    }
    {
        let guard = segs.lock().unwrap_or_else(|err| err.into_inner());
        if guard.iter().all(|seg| seg.done >= seg.end - seg.start + 1) {
            drop(guard);
            let _ = fs::remove_file(seg_path.as_ref());
            if final_path.exists() {
                let _ = fs::remove_file(final_path);
            }
            fs::rename(part_path, final_path).map_err(|err| err.to_string())?;
            return Ok((final_path.to_path_buf(), total, total as i64));
        }
        save_segments(&seg_path, &guard);
    }

    let stop = Arc::new(Mutex::new(StopGate { rank: 0, message: String::new() }));
    let gate = Arc::new(Mutex::new(SpeedGate::new(current_limit_kbps(inner))));
    let last_save = Arc::new(AtomicU64::new(0));
    // One meter for all segments: together they report one speed, a few times a second.
    let already: u64 = segs.lock().unwrap_or_else(|err| err.into_inner()).iter().map(|seg| seg.done).sum();
    let meter = Arc::new(Mutex::new(SpeedMeter::new(Instant::now(), already)));
    let count = segs.lock().unwrap_or_else(|err| err.into_inner()).len();

    thread::scope(|scope| {
        for index in 0..count {
            let segs = Arc::clone(&segs);
            let stop = Arc::clone(&stop);
            let gate = Arc::clone(&gate);
            let last_save = Arc::clone(&last_save);
            let meter = Arc::clone(&meter);
            let seg_path = Arc::clone(&seg_path);
            scope.spawn(move || {
                let (start, end, already) = {
                    let guard = segs.lock().unwrap_or_else(|err| err.into_inner());
                    let seg = &guard[index];
                    (seg.start, seg.end, seg.done)
                };
                let span = end - start + 1;
                if already >= span || stop.lock().unwrap_or_else(|err| err.into_inner()).rank >= STOP_FALLBACK {
                    return;
                }
                let resume_at = start + already;
                let response = match http_call(
                    apply_headers(agent.get(&item.url), item).set("Range", &format!("bytes={resume_at}-{end}")),
                ) {
                    Ok(response) => response,
                    Err(err) if is_forbidden(&err) || limits_connections(&err) => {
                        raise_stop(stop.as_ref(), STOP_FALLBACK, &err);
                        return;
                    }
                    Err(err) => {
                        raise_stop(stop.as_ref(), STOP_FAIL, &err);
                        return;
                    }
                };
                if response.status() != 206 {
                    raise_stop(stop.as_ref(), STOP_FALLBACK, &format!("HTTP {}", response.status()));
                    return;
                }
                let mut file = match OpenOptions::new().write(true).open(part_path) {
                    Ok(file) => file,
                    Err(err) => {
                        raise_stop(stop.as_ref(), STOP_FAIL, &err.to_string());
                        return;
                    }
                };
                if file.seek(SeekFrom::Start(resume_at)).is_err() {
                    raise_stop(stop.as_ref(), STOP_FAIL, "Could not seek the partial file.");
                    return;
                }
                let mut reader = response.into_reader();
                let mut buf = [0u8; 128 * 1024];
                let mut position = resume_at;
                while position <= end {
                    match control_of(inner, id) {
                        ControlFlag::Cancel => {
                            raise_stop(stop.as_ref(), STOP_CANCEL, "cancelled");
                            break;
                        }
                        ControlFlag::Pause => {
                            raise_stop(stop.as_ref(), STOP_PAUSE, "paused");
                            break;
                        }
                        ControlFlag::Run => {}
                    }
                    if stop.lock().unwrap_or_else(|err| err.into_inner()).rank >= STOP_FALLBACK {
                        break;
                    }
                    let read = match reader.read(&mut buf) {
                        Ok(0) => break,
                        Ok(n) => n,
                        Err(err) => {
                            raise_stop(stop.as_ref(), STOP_FAIL, &err.to_string());
                            break;
                        }
                    };
                    let room = (end - position + 1) as usize;
                    let to_write = read.min(room);
                    if let Err(err) = file.write_all(&buf[..to_write]) {
                        raise_stop(stop.as_ref(), STOP_FAIL, &err.to_string());
                        break;
                    }
                    position += to_write as u64;
                    let bytes: u64 = {
                        let mut guard = segs.lock().unwrap_or_else(|err| err.into_inner());
                        guard[index].done = guard[index].done.saturating_add(to_write as u64).min(span);
                        guard.iter().map(|seg| seg.done).sum()
                    };
                    {
                        let limit = current_limit_kbps(inner);
                        let mut speed = gate.lock().unwrap_or_else(|err| err.into_inner());
                        speed.limit_bps = u64::from(limit) * 1024;
                        speed.wait(to_write as u64);
                    }
                    let speed = meter
                        .lock()
                        .unwrap_or_else(|err| err.into_inner())
                        .tick(Instant::now(), bytes);
                    if let Some(speed) = speed {
                        patch_progress(app, inner, id, bytes, total as i64, speed);
                        // One writer for the sidecar: every ~500 ms is plenty.
                        let now = now_ms();
                        if now.saturating_sub(last_save.load(Ordering::Relaxed)) >= 500 {
                            last_save.store(now, Ordering::Relaxed);
                            let snapshot = segs.lock().unwrap_or_else(|err| err.into_inner()).clone();
                            save_segments(&seg_path, &snapshot);
                        }
                    }
                }
                let _ = file.flush();
                if position <= end && stop.lock().unwrap_or_else(|err| err.into_inner()).rank == 0 {
                    raise_stop(stop.as_ref(), STOP_FAIL, "Connection closed before the download finished");
                }
            });
        }
    });

    let snapshot = segs.lock().unwrap_or_else(|err| err.into_inner()).clone();
    save_segments(&seg_path, &snapshot);
    let stop = stop.lock().unwrap_or_else(|err| err.into_inner());
    let bytes: u64 = snapshot.iter().map(|seg| seg.done).sum();
    patch_progress(app, inner, id, bytes, total as i64, 0);

    if stop.message == "paused" || stop.rank == STOP_PAUSE {
        return Err("paused".into());
    }
    if stop.message == "cancelled" || stop.rank >= STOP_CANCEL {
        return Err("cancelled".into());
    }
    if stop.rank >= STOP_FALLBACK {
        let prefix = contiguous_prefix(&snapshot);
        if prefix >= total {
            let _ = fs::remove_file(seg_path.as_ref());
            if final_path.exists() {
                let _ = fs::remove_file(final_path);
            }
            fs::rename(part_path, final_path).map_err(|err| err.to_string())?;
            return Ok((final_path.to_path_buf(), total, total as i64));
        }
        if let Ok(file) = OpenOptions::new().write(true).open(part_path) {
            let _ = file.set_len(prefix);
        }
        let _ = fs::remove_file(seg_path.as_ref());
        if limits_connections(&stop.message) {
            // The refused connections still count for a moment.
            thread::sleep(Duration::from_secs(2));
        }
        return Err("fallback-single".into());
    }
    if stop.rank == STOP_FAIL {
        return Err(if stop.message.is_empty() {
            "The download failed.".into()
        } else {
            stop.message.clone()
        });
    }
    if snapshot.iter().any(|seg| seg.done < seg.end - seg.start + 1) {
        return Err("Connection closed before the download finished".into());
    }
    let _ = fs::remove_file(seg_path.as_ref());
    if final_path.exists() {
        let _ = fs::remove_file(final_path);
    }
    fs::rename(part_path, final_path).map_err(|err| err.to_string())?;
    Ok((final_path.to_path_buf(), total, total as i64))
}
