package com.cs4411.medialist;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;

import com.cs4411.medialist.MovieCatalog.Movie;

import java.util.List;
import java.util.function.BiConsumer;

final class MovieAdapter extends BaseAdapter {
    private final List<Movie> movies;
    private final int rowLayout;
    private final BiConsumer<View, Movie> bindMovie;

    MovieAdapter(List<Movie> movies, int rowLayout, BiConsumer<View, Movie> bindMovie) {
        this.movies = movies;
        this.rowLayout = rowLayout;
        this.bindMovie = bindMovie;
    }

    @Override
    public int getCount() {
        return movies.size();
    }

    @Override
    public Movie getItem(int position) {
        return movies.get(position);
    }

    @Override
    public long getItemId(int position) {
        return getItem(position).id();
    }

    @Override
    public boolean hasStableIds() {
        return true;
    }

    @Override
    public View getView(int position, View recycledView, ViewGroup parent) {
        View movieView = recycledView;
        if (movieView == null) {
            movieView = LayoutInflater.from(parent.getContext()).inflate(rowLayout, parent, false);
            movieView.setClipToOutline(true);
            movieView.setFocusable(false);
        }
        bindMovie.accept(movieView, getItem(position));
        return movieView;
    }
}
