from flask import Blueprint, render_template, request, redirect, url_for, flash, jsonify
from app.repositories.app_idea_repository import (
    AppIdeaRepository,
    APP_IDEA_STATUSES,
    APP_IDEA_PRIORITIES,
    APP_IDEA_SUGGESTED_AREAS,
)

app_ideas_bp = Blueprint('app_ideas', __name__)


@app_ideas_bp.route('/app-ideas')
def index():
    ideas = AppIdeaRepository.get_all()
    available_areas = sorted({i['area'] for i in ideas if i.get('area')})
    status_counts = {st: sum(1 for i in ideas if i['status'] == st) for st in APP_IDEA_STATUSES}
    return render_template(
        'app_ideas.html',
        ideas=ideas,
        available_areas=available_areas,
        status_counts=status_counts,
        statuses=APP_IDEA_STATUSES,
        priorities=APP_IDEA_PRIORITIES,
        suggested_areas=APP_IDEA_SUGGESTED_AREAS,
    )


@app_ideas_bp.route('/app-ideas/add', methods=['POST'])
def add_idea():
    try:
        AppIdeaRepository.create({
            'title': request.form.get('title', ''),
            'details': request.form.get('details', ''),
            'area': request.form.get('area', 'General'),
            'status': request.form.get('status', 'Idea'),
            'priority': request.form.get('priority', 'Medium'),
            'is_pinned': bool(request.form.get('is_pinned')),
        })
        flash("App idea saved.", "success")
    except Exception as e:
        flash(f"Failed to save idea: {e}", "danger")
    return redirect(url_for('app_ideas.index'))


@app_ideas_bp.route('/app-ideas/edit/<int:idea_id>', methods=['POST'])
def edit_idea(idea_id: int):
    try:
        AppIdeaRepository.update(idea_id, {
            'title': request.form.get('title', ''),
            'details': request.form.get('details', ''),
            'area': request.form.get('area', 'General'),
            'status': request.form.get('status', 'Idea'),
            'priority': request.form.get('priority', 'Medium'),
            'is_pinned': bool(request.form.get('is_pinned')),
        })
        flash("App idea updated.", "success")
    except Exception as e:
        flash(f"Failed to update idea: {e}", "danger")
    return redirect(url_for('app_ideas.index'))


@app_ideas_bp.route('/app-ideas/<int:idea_id>/toggle-pin', methods=['POST'])
def toggle_pin(idea_id: int):
    try:
        pinned = AppIdeaRepository.toggle_pin(idea_id)
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest' or 'application/json' in request.headers.get('Accept', ''):
            return jsonify({'success': True, 'is_pinned': pinned})
        flash("Idea pinned." if pinned else "Idea unpinned.", "success")
    except Exception as e:
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest' or 'application/json' in request.headers.get('Accept', ''):
            return jsonify({'success': False, 'error': str(e)}), 400
        flash(f"Error: {e}", "danger")
    return redirect(url_for('app_ideas.index'))


@app_ideas_bp.route('/app-ideas/<int:idea_id>/status', methods=['POST'])
def set_status(idea_id: int):
    status_val = request.form.get('status') or (request.get_json(silent=True) or {}).get('status') or 'Idea'
    try:
        resolved = AppIdeaRepository.set_status(idea_id, status_val)
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest' or 'application/json' in request.headers.get('Accept', ''):
            return jsonify({'success': True, 'status': resolved})
        flash(f"Marked idea as {resolved}.", "success")
    except Exception as e:
        if request.headers.get('X-Requested-With') == 'XMLHttpRequest' or 'application/json' in request.headers.get('Accept', ''):
            return jsonify({'success': False, 'error': str(e)}), 400
        flash(f"Error: {e}", "danger")
    return redirect(url_for('app_ideas.index'))


@app_ideas_bp.route('/app-ideas/delete/<int:idea_id>', methods=['POST'])
def delete_idea(idea_id: int):
    AppIdeaRepository.delete(idea_id)
    flash("App idea deleted.", "info")
    return redirect(url_for('app_ideas.index'))
